package vscextension

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.anon.MakeDirectoryOptionsrecur
import typings.node.{nodeColonfsMod, osMod, pathMod}
import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*
import com.ecofunctor.vsc.io.{process => nodeProcess, *}
import typings.node.bufferMod.global.BufferEncoding

/** Provides functionality to import and prepare a PlatformIO compilation database for clangd.
  */
object pioClangd {
  private val clangdExtensionId = "llvm-vs-code-extensions.vscode-clangd"
  private val sourceExtensions =
    Set(".h", ".hpp", ".c", ".cpp", ".cc", ".cxx", ".ino")
  val clangInfoFile = "compile_commands.json"
  private val ignoredDirectories =
    Set(".git", ".pio", "node_modules", "build", "__pycache__")

  final case class ImportReport(
      sourceEntryCount: Int,
      processedEntryCount: Int,
      processedDatabasePath: String,
      queryDrivers: Seq[String],
      cliOutput: String
  )

  /** starts the clangd import process
    *
    * @throws IllegalStateException
    *   if no PlatformIO project is found
    */
  def clangImport(): Unit = {
    val projDir =
      pioProject
        .getProjectDir()

    projDir
      .flatMap {
        case Some(projectDir) =>
          setClangEnv(projectDir).map(_.map(projectDir -> _))
        case None =>
          vscode.window.showErrorMessage(
            "pio-scala: No platformio.ini found in current folder/workspace"
          )
          Future.successful(None)
      }
      .flatMap {
        case Some((projectDir, environment)) =>
          importForEnvironment(projectDir, environment)
        case None => Future.successful(())
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(s"pio-scala clangd import failed: $error")
      }
  }

  def importForEnvironment(projectDir: String, environment: String): Future[Unit] =
    prepareDatabase(projectDir, environment).flatMap(configureClangd)

  def prepareDatabase(projectDir: String, environment: String): Future[ImportReport] =
    runCompiledbWithProgress(projectDir, environment).flatMap { cliOutput =>
      Future {
        val sourcePath = pathMod.join(projectDir, clangInfoFile)
        if (!nodeColonfsMod.existsSync(sourcePath))
          throw new IllegalStateException(
            s"PlatformIO did not create $sourcePath"
          )

        val raw = fileIO.readFile(sourcePath)
        val parsed =
          js.JSON.parse(raw).asInstanceOf[js.Array[js.Dynamic]]
        val corePackagesDir = platformIoPackagesDir
        val resolveCache = mutable.Map.empty[String, Option[String]]
        val result = clangCompilationDB.process(
          raw,
          projectDir,
          projectSourceFiles(projectDir),
          isWindows,
          compiler =>
            resolveCache.getOrElseUpdate(
              compiler,
              resolvePlatformIoCompiler(compiler, corePackagesDir)
            )
        )

        val processedDir = pathMod.join(projectDir, ".cache", "clangd")
        nodeColonfsMod.mkdirSync(
          processedDir,
          MakeDirectoryOptionsrecur().setRecursive(true)
        )
        val processedPath = pathMod.join(processedDir, clangInfoFile)
        if (
          !nodeColonfsMod.existsSync(processedPath) ||
          fileIO.readFile(processedPath) != result.json
        )
          nodeColonfsMod.writeFileSync(processedPath, result.json)

        ImportReport(
          sourceEntryCount = parsed.length,
          processedEntryCount = result.entryCount,
          processedDatabasePath = processedPath,
          queryDrivers = result.queryDrivers,
          cliOutput = cliOutput
        )
      }
    }

  private def runCompiledbWithProgress(
      projectDir: String,
      environment: String
  ): Future[String] = {
    val options = vscode
      .ProgressOptions(vscode.ProgressLocation.Notification)
      .setLocation(vscode.ProgressLocation.Notification)
      .setTitle(s"Preparing clangd database: $environment")
      .setCancellable(true)

    vscode.window
      .withProgress[String](
        options,
        (_, token) =>
          runCompiledb(projectDir, environment, token).toJSPromise
            .asInstanceOf[typings.std.PromiseLike[String]]
      )
      .toFuture
  }

  private def runCompiledb(
      projectDir: String,
      environment: String,
      token: vscode.CancellationToken
  ): Future[String] = {
    val completed = Promise[String]()
    val output = new StringBuilder
    val child = nodeProcess.spawn(
      "pio",
      Seq("run", "--target", "compiledb", "--environment", environment).toJSArray,
      projectDir
    )
    val cancellationSubscription =
      token.onCancellationRequested(_ => child.kill())

    child.stdout
      .setEncoding(BufferEncoding.utf8)
      .on(
        "data",
        chunk => output.append(chunk.asInstanceOf[String])
      )
    child.stderr
      .setEncoding(BufferEncoding.utf8)
      .on(
        "data",
        chunk => output.append(chunk.asInstanceOf[String])
      )
    child.on(
      "error",
      error =>
        completed.tryFailure(
          new IllegalStateException(s"Could not start PlatformIO: $error")
        )
    )
    child.on(
      "close",
      { code =>
        val exitCode =
          if (js.typeOf(code) == "number") code.asInstanceOf[Double].toInt
          else 1
        val capturedOutput = output.toString
        if (exitCode == 0) completed.trySuccess(capturedOutput)
        else
          completed.tryFailure(
            new IllegalStateException(
              s"PlatformIO compiledb target failed (exit code $exitCode):\n$capturedOutput"
            )
          )
      }
    )
    completed.future.andThen { case _ => cancellationSubscription.dispose() }
  }

  private[vscextension] def configureClangd(report: ImportReport): Future[Unit] =
    vscode.extensions.getExtension[js.Any](clangdExtensionId).toOption match {
      case None =>
        vscode.window.showErrorMessage(
          s"clangd extension is not installed. Prepared ${report.processedEntryCount} compilation database entries at ${report.processedDatabasePath}."
        )
        Future.successful(())
      case Some(_) =>
        val config = vscode.workspace.getConfiguration("clangd").asInstanceOf[js.Dynamic]
        val currentArgs =
          config
            .applyDynamic("get")("arguments", js.Array[String]())
            .asInstanceOf[js.Array[String]]
            .iterator
            .toSeq
        val managedPrefixes =
          Seq("--compile-commands-dir=", "--query-driver=")
        val configuredArgs =
          currentArgs.filterNot(argument => managedPrefixes.exists(argument.startsWith)) ++
            Seq(
              s"--compile-commands-dir=${forwardSlashes(pathMod.dirname(report.processedDatabasePath))}",
              s"--query-driver=${report.queryDrivers.mkString(",")}"
            )
        config
          .applyDynamic("update")(
            "arguments",
            configuredArgs.toJSArray,
            vscode.ConfigurationTarget.Workspace
          )
          .asInstanceOf[js.Promise[js.Any]]
          .toFuture
          .flatMap(_ =>
            vscode.commands
              .executeCommand[js.Any]("clangd.restart")
              .toFuture
              .map(_ => ())
          )
          .map { _ =>
            vscode.window.showInformationMessage(
              s"Prepared ${report.processedEntryCount} compilation database entries for clangd."
            )
            ()
          }
    }

  private def setClangEnv(projectDir: String): Future[Option[String]] =
    vscode.workspace
      .openTextDocument(
        vscode.Uri.file(pathMod.join(projectDir, "platformio.ini"))
      )
      .toFuture
      .flatMap { document =>
        val environments = PioIniParser.environments(document.getText())
        val defaults =
          PioIniParser.defaultEnvironments(document.getText()).filter(environments.contains)
        val preferred = if (defaults.size == 1) defaults.headOption else None
        preferred.orElse(if (environments.size == 1) environments.headOption else None) match {
          case Some(environment)            => Future.successful(Some(environment))
          case None if environments.isEmpty =>
            Future.failed(
              new IllegalStateException("No [env:...] sections found in platformio.ini")
            )
          case None =>
            vscode.window
              .showQuickPick(
                environments.toJSArray,
                vscode
                  .QuickPickOptions()
                  .setTitle("Select PlatformIO environment for clangd")
                  .setPlaceHolder("Choose the environment used to generate compile_commands.json")
              )
              .toFuture
              .map(_.toOption)
        }
      }

  private def projectSourceFiles(projectDir: String): Seq[String] = {
    def walk(directory: String): Seq[String] =
      nodeColonfsMod
        .readdirSync(directory)
        .asInstanceOf[js.Array[String]]
        .iterator
        .toSeq
        .flatMap { name =>
          val fullPath = pathMod.join(directory, name)
          val stat = nodeColonfsMod
            .lstatSync(fullPath)
            .toOption
            .getOrElse(throw new IllegalStateException(s"Could not inspect $fullPath"))
          if (stat.isDirectory()) {
            if (name.startsWith(".") || ignoredDirectories.contains(name)) Seq.empty
            else walk(fullPath)
          } else if (sourceExtensions.exists(name.toLowerCase.endsWith)) {
            Seq(pathMod.normalize(fullPath))
          } else Seq.empty
        }

    walk(projectDir)
  }

  private def platformIoPackagesDir: String = {
    val configuredCoreDir =
      js.Dynamic.global.process.env.PLATFORMIO_CORE_DIR
    val coreDir =
      if (js.typeOf(configuredCoreDir) == "string")
        configuredCoreDir.asInstanceOf[String]
      else pathMod.join(osMod.homedir(), ".platformio")
    pathMod.join(coreDir, "packages")
  }

  private def resolvePlatformIoCompiler(
      compiler: String,
      packagesDir: String
  ): Option[String] = {
    val packageNames =
      nodeColonfsMod
        .readdirSync(packagesDir)
        .asInstanceOf[js.Array[String]]
        .iterator
        .filter(name => name.startsWith("toolchain-") || name.startsWith("tool-"))
        .toSeq
    val names =
      if (isWindows && !compiler.toLowerCase.endsWith(".exe"))
        Seq(s"$compiler.exe", compiler)
      else Seq(compiler)
    packageNames.iterator
      .flatMap(packageName =>
        names.iterator.map(name => pathMod.join(packagesDir, packageName, "bin", name))
      )
      .find(nodeColonfsMod.existsSync(_))
  }

  private def isWindows: Boolean =
    js.Dynamic.global.process.platform.asInstanceOf[String] == "win32"

  private def forwardSlashes(value: String): String = value.replace('\\', '/')
}
