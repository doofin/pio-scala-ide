package vscextension

object PioIniParser {
  val pioIniFileName = "platformio.ini"

  /** Represents a section in platformio.ini file.
    *
    * @param name
    *   the name of the section
    * @param startLine
    *   the line number where the section starts
    * @param endLineExclusive
    *   the line number where the section ends (exclusive)
    */
  final case class PioIniSection(
      name: String,
      startLine: Int,
      endLineEx: Int
  )
  private val SectionHeader = """^\[([^\[\]]+)\]$""".r
  private val DefaultEnvsLine = """(?i)^(\s*default_envs\s*=\s*)(.*)$""".r
  private val EnvironmentReferenceLine =
    """(?i)^(\s*)(default_envs|extends)(\s*=\s*)(.*)$""".r

  def environments(text: String): Seq[String] =
    parseToSection(text)
      .filter(_.name.startsWith("env:"))
      .map(_.name.stripPrefix("env:"))

  def defaultEnvironments(text: String): Seq[String] = {
    val lines = text.split("\r\n|\n", -1).toIndexedSeq
    parseToSection(text)
      .find(_.name == "platformio")
      .flatMap { section =>
        lines
          .slice(section.startLine + 1, section.endLineEx)
          .collectFirst { case DefaultEnvsLine(_, rawValue) =>
            val commentIndex = rawValue.indexWhere(char => char == '#' || char == ';')
            val value =
              if (commentIndex >= 0) rawValue.take(commentIndex)
              else rawValue
            value.split(",").iterator.map(_.trim).filter(_.nonEmpty).toSeq
          }
      }
      .getOrElse(Seq.empty)
  }

  def environmentDefinitionAt(
      text: String,
      lineNumber: Int,
      column: Int
  ): Option[PioIniSection] = {
    val lines = text.split("\r\n|\n", -1).toIndexedSeq
    val sections = parseToSection(text)

    for {
      line <- lines.lift(lineNumber)
      currentSection <- sections.find(section =>
        lineNumber >= section.startLine && lineNumber < section.endLineEx
      )
      matchData <- line match {
        case EnvironmentReferenceLine(_, key, _, rawValue) =>
          val isSupportedReference =
            (key.equalsIgnoreCase("default_envs") && currentSection.name == "platformio") ||
              (key.equalsIgnoreCase("extends") && currentSection.name.startsWith("env:"))
          if (isSupportedReference) {
            val valueOffset = line.indexOf(rawValue, line.indexOf('=') + 1)
            Some(rawValue -> valueOffset)
          } else None
        case _ => None
      }
      (rawValue, valueOffset) = matchData
      environment <- referencedEnvironmentAt(rawValue, valueOffset, column)
      section <- sections.find(_.name == s"env:$environment")
    } yield section
  }

  private def referencedEnvironmentAt(
      rawValue: String,
      valueOffset: Int,
      column: Int
  ): Option[String] = {
    val commentIndex = rawValue.indexWhere(char => char == '#' || char == ';')
    val value =
      if (commentIndex >= 0) rawValue.take(commentIndex)
      else rawValue
    val tokens = value.split(",", -1).toIndexedSeq
    val offsets = tokens.scanLeft(valueOffset)((offset, token) => offset + token.length + 1)
    tokens.zip(offsets).collectFirst {
      case (token, offset)
          if token.trim.nonEmpty &&
            column >= offset + token.length - token.dropWhile(_.isWhitespace).length &&
            column < offset + token.length - token
              .dropWhile(_.isWhitespace)
              .length + token.trim.length =>
        token.trim.stripPrefix("env:")
    }
  }

  def setDefaultEnvironment(text: String, environment: String): String = {
    require(environment.nonEmpty, "Environment name must not be empty")

    val lineEnding = if (text.contains("\r\n")) "\r\n" else "\n"
    val lines = text.split("\r\n|\n", -1).toBuffer
    val platformioHeader = lines.indexWhere { line =>
      line.trim match {
        case SectionHeader(name) => name.trim == "platformio"
        case _                   => false
      }
    }

    if (platformioHeader < 0) {
      val separator =
        if (text.isEmpty || text.endsWith(lineEnding)) "" else lineEnding
      s"$text${separator}[platformio]${lineEnding}default_envs = $environment"
    } else {
      val nextHeader = ((platformioHeader + 1) until lines.length)
        .find { index =>
          lines(index).trim match {
            case SectionHeader(_) => true
            case _                => false
          }
        }
        .getOrElse(lines.length)
      val existingDefault = ((platformioHeader + 1) until nextHeader).find { index =>
        lines(index) match {
          case DefaultEnvsLine(_, _) => true
          case _                     => false
        }
      }

      existingDefault match {
        case Some(index) =>
          lines(index) match {
            case DefaultEnvsLine(prefix, rawValue) =>
              val commentIndex = rawValue.indexWhere(char => char == '#' || char == ';')
              val commentStart =
                if (commentIndex < 0) -1
                else {
                  var start = commentIndex
                  while (start > 0 && rawValue(start - 1).isWhitespace) start -= 1
                  start
                }
              val trailingComment =
                if (commentStart < 0) ""
                else rawValue.substring(commentStart)
              lines(index) = s"$prefix$environment$trailingComment"
            case _ => ()
          }
        case None =>
          val insertionIndex =
            if (nextHeader == lines.length && lines.lastOption.contains("")) lines.length - 1
            else nextHeader
          lines.insert(insertionIndex, s"default_envs = $environment")
      }
      lines.mkString(lineEnding)
    }
  }

  def parseToSection(text: String): Seq[PioIniSection] = {
    val lines = text.split("\n", -1).toIndexedSeq
    val headers = lines.zipWithIndex.flatMap { case (line, lineNumber) =>
      line.trim match {
        case SectionHeader(rawName) =>
          val name = rawName.trim
          Some(name -> lineNumber)
        case _ =>
          None
      }
    }

    headers.zipWithIndex
      .map { case ((name, startLine), index) =>
        val endLineExclusive =
          headers.lift(index + 1).map(_._2).getOrElse(lines.length)
        PioIniSection(name, startLine, endLineExclusive)
      }
      .filter { section =>
        section.name == "platformio" ||
        (section.name.startsWith("env:") && section.name.stripPrefix("env:").nonEmpty)
      }
  }

}
