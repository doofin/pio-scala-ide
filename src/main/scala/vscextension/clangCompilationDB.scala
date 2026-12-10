package vscextension

import scala.collection.mutable
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod

/** Processes a compilation database for clang, normalizing entries and generating synthetic entries
  * as needed.
  */
object clangCompilationDB {
  final case class Result(
      json: String,
      entryCount: Int,
      queryDrivers: Seq[String]
  )

  private final case class Entry(
      directory: String,
      file: String,
      arguments: Vector[String]
  )

  def process(
      raw: String,
      projectDir: String,
      projectFiles: Seq[String],
      isWindows: Boolean,
      resolveCompiler: String => Option[String]
  ): Result = {
    val rawEntries =
      js.JSON.parse(raw).asInstanceOf[js.Array[js.Dynamic]]
    val entries =
      rawEntries.iterator.map(parseEntry(_, projectDir, isWindows)).toVector

    if (entries.isEmpty)
      throw new IllegalArgumentException("PlatformIO generated an empty compilation database")

    val normalizedEntries = entries.map { entry =>
      val directory = absolute(projectDir, entry.directory)
      val file = absolute(directory, entry.file)
      val args = normalizeCompiler(entry.arguments, resolveCompiler)
      Entry(directory, file, absolutizeIncludes(args, directory))
    }

    val existingFiles = normalizedEntries.iterator.map(_.file).toSet
    val projectEntries =
      normalizedEntries.filter(entry => isWithinProject(projectDir, entry.file))
    val syntheticEntries =
      projectEntries
        .sortBy(entry => -includeFlagCount(entry.arguments))
        .headOption
        .toSeq
        .flatMap(template =>
          projectFiles
            .map(pathMod.normalize(_))
            .filterNot(existingFiles)
            .map(file => syntheticEntry(template, file, isWindows))
        )

    val finalEntries = normalizedEntries ++ syntheticEntries
    val drivers =
      finalEntries.iterator
        .flatMap(_.arguments.headOption)
        .filter(pathMod.isAbsolute(_))
        .map(forwardSlashes)
        .toSeq
        .distinct

    val jsonEntries = js.Array(
      finalEntries.map { entry =>
        js.Dynamic.literal(
          directory = forwardSlashes(entry.directory),
          file = forwardSlashes(entry.file),
          arguments = entry.arguments.toJSArray
        )
      }*
    )
    Result(js.JSON.stringify(jsonEntries, null, 2) + "\n", finalEntries.size, drivers)
  }

  private def parseEntry(
      raw: js.Dynamic,
      projectDir: String,
      isWindows: Boolean
  ): Entry = {
    val directory = stringProperty(raw, "directory").getOrElse(projectDir)
    val file = stringProperty(raw, "file").getOrElse {
      throw new IllegalArgumentException("Compilation database entry has no file path")
    }
    val argumentValue = raw.selectDynamic("arguments")
    val arguments =
      if (js.typeOf(argumentValue) == "object") {
        argumentValue
          .asInstanceOf[js.Array[js.Any]]
          .iterator
          .map(_.asInstanceOf[String])
          .toVector
      } else {
        stringProperty(raw, "command")
          .map(tokenize(_, isWindows))
          .getOrElse(Vector.empty)
      }

    if (arguments.isEmpty)
      throw new IllegalArgumentException(
        s"Compilation database entry for '$file' has no command or arguments"
      )

    Entry(directory, file, arguments)
  }

  private def stringProperty(value: js.Dynamic, name: String): Option[String] = {
    val property = value.selectDynamic(name)
    if (js.typeOf(property) == "string") Some(property.asInstanceOf[String])
    else None
  }

  private def tokenize(command: String, isWindows: Boolean): Vector[String] = {
    val tokens = mutable.ArrayBuffer.empty[String]
    val current = new StringBuilder
    var hasContent = false
    var inSingle = false
    var inDouble = false
    var index = 0

    while (index < command.length) {
      val character = command(index)
      if (character == '\\' && !inSingle && index + 1 < command.length) {
        if (isWindows) {
          var slashCount = 0
          while (index < command.length && command(index) == '\\') {
            slashCount += 1
            index += 1
          }
          if (index < command.length && command(index) == '"') {
            current.append("\\" * (slashCount / 2))
            if (slashCount % 2 == 1) current.append('"')
            else inDouble = !inDouble
            hasContent = true
          } else {
            current.append("\\" * slashCount)
            index -= 1
          }
        } else {
          val next = command(index + 1)
          if (
            inDouble &&
            next != '$' &&
            next != '`' &&
            next != '"' &&
            next != '\\' &&
            next != '\n'
          ) {
            current.append('\\').append(next)
          } else current.append(next)
          index += 1
          hasContent = true
        }
      } else if (character == '\'' && !inDouble && !isWindows) {
        inSingle = !inSingle
        hasContent = true
      } else if (character == '"' && !inSingle) {
        inDouble = !inDouble
        hasContent = true
      } else if (
        (character == ' ' || character == '\t' || character == '\r' || character == '\n') &&
        !inSingle &&
        !inDouble
      ) {
        if (current.nonEmpty || hasContent) {
          tokens += current.toString
          current.clear()
          hasContent = false
        }
      } else {
        current.append(character)
        hasContent = true
      }
      index += 1
    }

    if (current.nonEmpty || hasContent) tokens += current.toString
    tokens.toVector
  }

  private def normalizeCompiler(
      arguments: Vector[String],
      resolveCompiler: String => Option[String]
  ): Vector[String] =
    arguments.headOption match {
      case Some(compiler) if !compiler.contains("/") && !compiler.contains("\\") =>
        resolveCompiler(compiler).fold(arguments)(resolved => resolved +: arguments.tail)
      case Some(compiler) =>
        forwardSlashes(compiler) +: arguments.tail
      case None => arguments
    }

  private def absolutizeIncludes(arguments: Vector[String], directory: String): Vector[String] = {
    val flags = Seq("-isystem", "-iquote", "-idirafter", "-I")
    val result = mutable.ArrayBuffer.empty[String]
    var index = 0
    while (index < arguments.length) {
      val argument = arguments(index)
      if (flags.contains(argument) && index + 1 < arguments.length) {
        result += argument
        result += absolute(directory, arguments(index + 1))
        index += 2
      } else {
        flags.find(flag => argument.startsWith(flag) && argument.length > flag.length) match {
          case Some(flag) =>
            result += flag + absolute(directory, argument.substring(flag.length))
          case None =>
            result += argument
        }
        index += 1
      }
    }
    result.toVector
  }

  private def syntheticEntry(
      template: Entry,
      file: String,
      isWindows: Boolean
  ): Entry = {
    val nullDevice = if (isWindows) "NUL" else "/dev/null"
    val args = mutable.ArrayBuffer.empty[String]
    var index = 0
    while (index < template.arguments.length) {
      val argument = template.arguments(index)
      if (argument == "-o" && index + 1 < template.arguments.length) {
        args += "-o"
        args += nullDevice
        index += 2
      } else {
        val resolved =
          if (pathMod.isAbsolute(argument)) argument
          else pathMod.resolve(template.directory, argument)
        args += (if (pathMod.normalize(resolved) == template.file) file else argument)
        index += 1
      }
    }
    if (
      isHeader(file) &&
      isCxxCommand(template.arguments) &&
      !args.contains("-x")
    ) {
      val outputIndex = args.indexOf("-o")
      val insertAt = if (outputIndex >= 0) outputIndex else 1
      args.insert(insertAt, "c++")
      args.insert(insertAt, "-x")
    }
    Entry(template.directory, file, args.toVector)
  }

  private def isHeader(file: String): Boolean =
    Set(".h", ".hpp", ".hh", ".hxx").contains(pathMod.extname(file).toLowerCase)

  private def isCxxCommand(arguments: Vector[String]): Boolean =
    arguments.exists(argument =>
      argument == "c++" ||
        argument == "c++-header" ||
        argument == "--driver-mode=g++" ||
        (argument.startsWith("-std=") && argument.contains("++"))
    ) || arguments.headOption.exists { compiler =>
      pathMod.basename(compiler).toLowerCase.stripSuffix(".exe").endsWith("++")
    }

  private def includeFlagCount(arguments: Vector[String]): Int =
    arguments.count(argument =>
      argument == "-I" ||
        argument.startsWith("-I") ||
        argument == "-isystem" ||
        argument.startsWith("-isystem") ||
        argument == "-iquote" ||
        argument.startsWith("-iquote") ||
        argument == "-idirafter" ||
        argument.startsWith("-idirafter")
    )

  private def isWithinProject(projectDir: String, file: String): Boolean = {
    val relative = pathMod.relative(projectDir, file)
    relative.nonEmpty &&
    relative != ".." &&
    !relative.startsWith("../") &&
    !relative.startsWith("..\\") &&
    !pathMod.isAbsolute(relative)
  }

  private def absolute(directory: String, value: String): String =
    pathMod.normalize(pathMod.resolve(directory, value))

  private def forwardSlashes(value: String): String = value.replace('\\', '/')
}
