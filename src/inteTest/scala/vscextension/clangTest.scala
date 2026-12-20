package vscextension

import munit.FunSuite
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.timers.setTimeout

import typings.node.{nodeColonfsMod, osMod, pathMod}
import typings.vscode.mod as vscode
import com.ecofunctor.vsc.io.{process => nodeProcess, *}
import com.ecofunctor.vsc.facade.vscodeUtils.*
import typings.node.bufferMod.global.BufferEncoding

class clangTest extends FunSuite {
  private val clangdExtensionId = "llvm-vs-code-extensions.vscode-clangd"

  test("normalizes compilation commands and adds uncovered project files") {
    val projectDir = "/tmp/pio-clangd-fixture"
    val sourceFile = pathMod.join(projectDir, "src", "main.cpp")
    val headerFile = pathMod.join(projectDir, "include", "board.hpp")
    val raw =
      """[{"directory":"/tmp/pio-clangd-fixture","file":"src/main.cpp","command":"arm-none-eabi-g++ -I\"include files\" -isystem sys -c src/main.cpp -o build/main.o"}]"""

    val processed = clangCompilationDB.process(
      raw,
      projectDir,
      Seq(headerFile),
      isWindows = false,
      resolveCompiler = _ => Some("/pio/packages/toolchain/bin/arm-none-eabi-g++")
    )
    val entries =
      js.JSON.parse(processed.json).asInstanceOf[js.Array[js.Dynamic]]
    val sourceEntry = entries(0)
    val sourceArgs =
      sourceEntry.selectDynamic("arguments").asInstanceOf[js.Array[String]].iterator.toSeq
    val headerEntry = entries(1)
    val headerArgs =
      headerEntry.selectDynamic("arguments").asInstanceOf[js.Array[String]].iterator.toSeq

    assertEquals(entries.length, 2)
    assertEquals(sourceEntry.selectDynamic("file").asInstanceOf[String], sourceFile)
    assertEquals(js.typeOf(sourceEntry.selectDynamic("command")), "undefined")
    assertEquals(sourceArgs.head, "/pio/packages/toolchain/bin/arm-none-eabi-g++")
    assert(sourceArgs.contains(s"-I${pathMod.join(projectDir, "include files")}"))
    assert(sourceArgs.contains("-isystem"))
    assert(sourceArgs.contains(pathMod.join(projectDir, "sys")))
    assertEquals(headerEntry.selectDynamic("file").asInstanceOf[String], headerFile)
    assert(headerArgs.contains("/dev/null"))
    assert(
      headerArgs.sliding(2).exists(_ == Seq("-x", "c++")),
      "synthetic C++ headers should be parsed in C++ mode"
    )
    assertEquals(processed.queryDrivers, Seq("/pio/packages/toolchain/bin/arm-none-eabi-g++"))
  }

  test("runs PlatformIO compiledb and writes clangd-ready output") {
    val projectDir = IntegrationTestResources.project("32f401")
    val sourcePath = pathMod.join(projectDir, pioClangd.clangInfoFile)

    pioClangd.prepareDatabase(projectDir, "blackpill_f401ce").map { report =>
      assert(report.cliOutput.contains("SUCCESS"), "expected successful PlatformIO output")
      assert(
        report.cliOutput.contains("compile_commands.json"),
        "expected the CLI output to identify the generated database"
      )
      assert(report.sourceEntryCount > 0, "expected PlatformIO to emit compile commands")
      assert(report.processedEntryCount >= report.sourceEntryCount)
      assert(report.queryDrivers.nonEmpty, "expected absolute PlatformIO compiler paths")
      assert(
        nodeColonfsMod.existsSync(report.processedDatabasePath),
        "expected the processed database to be written for clangd"
      )

      val processed =
        js.JSON
          .parse(fileIO.readFile(report.processedDatabasePath))
          .asInstanceOf[js.Array[js.Dynamic]]
      assertEquals(processed.length, report.processedEntryCount)
      assert(
        processed.forall(entry =>
          js.typeOf(entry.selectDynamic("arguments")) == "object" &&
            js.typeOf(entry.selectDynamic("command")) == "undefined"
        ),
        "clangd output should use argument arrays rather than shell command strings"
      )
      assert(
        nodeColonfsMod.existsSync(sourcePath),
        "PlatformIO's original compilation database should be preserved"
      )
    }
  }

  test("uses the ESP32-C3 PlatformIO compiler with clangd".ignore) {
    // This test is ignored as taking 6s
    if (!clangdExistsOnPath) {
      consoleLog("Skipped ESP32-C3 clangd test: clangd was not found on PATH.")
      Future.successful(())
    } else {
      val projectDir =
        pathMod.join(vscode.workspace.rootPath.get, "src-ref", "ESP32C3demo")

      pioClangd
        .prepareDatabase(projectDir, "esp32c3-vibevk1")
        .flatMap { report =>
          assert(
            report.queryDrivers.exists(_.contains("riscv32-esp-elf-g++")),
            s"Expected the ESP32-C3 GCC toolchain in query drivers, found ${report.queryDrivers}"
          )
          runClangdCheck(projectDir, report, "src/vibevk1/bleKbTouch.h").map {
            case (exitCode, output) =>
              assertEquals(
                exitCode,
                0,
                s"clangd failed to analyze the ESP32-C3 source:\n$output"
              )
              assert(
                output.contains("Compile command from CDB is:") &&
                  output.contains("riscv32-esp-elf-g++"),
                s"clangd did not use the ESP32-C3 compilation command:\n$output"
              )
          }
        }
    }
  }

  test("invokes clangd against the processed compilation database") {
    if (!clangdExistsOnPath) {
      js.Dynamic.global.console.log(
        "Skipped clangd database integration test: clangd was not found on PATH."
      )
      Future.successful(())
    } else {
      val projectDir =
        IntegrationTestResources.project("32f401")

      pioClangd
        .prepareDatabase(projectDir, "blackpill_f401ce")
        .flatMap { report =>
          runClangdCheck(projectDir, report).map { case (exitCode, output) =>
            val databaseDir = pathMod.dirname(report.processedDatabasePath)
            // don't print the clangd output as this is too verbose
            // consoleLog("clangd check output:\n" + output)

            assert(
              output.contains(s"Loaded compilation database from $databaseDir"),
              s"clangd did not load the processed database:\n$output"
            )
            assert(
              output.contains("Compile command from CDB is:"),
              s"clangd did not select a command from the database:\n$output"
            )
            assert(
              output.contains(report.queryDrivers.head),
              s"clangd did not use the PlatformIO compiler from the database:\n$output"
            )
            assert(
              exitCode == 0 || output.toLowerCase.contains("error") ||
                output.toLowerCase.contains("warning"),
              s"clangd exited with $exitCode without reporting diagnostics:\n$output"
            )
          }
        }
    }
  }

  test("adds a C++ docstring action and provides go to definition through clangd") {
    val clangdExtension =
      vscode.extensions.getExtension[js.Any](clangdExtensionId).toOption

    if (clangdExtension.isEmpty) {
      consoleLog(s"Skipped clangd navigation test: $clangdExtensionId is not installed.")
      Future.successful(())
    } else if (!clangdExistsOnPath) {
      consoleLog("Skipped clangd navigation test: clangd was not found on PATH.")
      Future.successful(())
    } else {
      val projectDir =
        nodeColonfsMod
          .mkdtempSync(pathMod.join(osMod.tmpdir(), "pio-scala-clangd-vscode-"))
          .toString
      val includeDir = pathMod.join(projectDir, "include")
      val sourceDir = pathMod.join(projectDir, "src")
      nodeColonfsMod.mkdirSync(includeDir)
      nodeColonfsMod.mkdirSync(sourceDir)
      nodeColonfsMod.writeFileSync(
        pathMod.join(projectDir, "platformio.ini"),
        """[env:blackpill_f401ce]
platform = ststm32
board = blackpill_f401ce
framework = arduino
"""
      )
      val headerPath = pathMod.join(includeDir, "pio_scala_clangd_target.hpp")
      val sourcePath = pathMod.join(sourceDir, "main.cpp")
      nodeColonfsMod.writeFileSync(
        headerPath,
        "inline int pioScalaClangdTarget() { return 42; }\n"
      )
      nodeColonfsMod.writeFileSync(
        sourcePath,
        """#include "pio_scala_clangd_target.hpp"
int pioScalaClangdUse() { return pioScalaClangdTarget(); }
"""
      )

      val previousArguments = clangdWorkspaceArguments
      val work =
        clangdExtension.get
          .activate()
          .toFuture
          .flatMap(_ => pioClangd.prepareDatabase(projectDir, "blackpill_f401ce"))
          .flatMap { report =>
            pioClangd.configureClangd(report).flatMap { _ =>
              vscode.workspace
                .openTextDocument(vscode.Uri.file(sourcePath))
                .toFuture
                .flatMap { document =>
                  vscode.window.showTextDocument(document).toFuture.flatMap { _ =>
                    val actionPosition =
                      document.positionAt(document.getText().indexOf("pioScalaClangdUse"))
                    vscode.commands
                      .executeCommand[js.Array[js.Dynamic]](
                        "vscode.executeCodeActionProvider",
                        document.uri,
                        new vscode.Range(actionPosition, actionPosition)
                      )
                      .toFuture
                      .flatMap { actions =>
                        val docstringAction = actions.iterator.find(action =>
                          action.selectDynamic("title").asInstanceOf[String] ==
                            "Generate C++ docstring"
                        )
                        assert(docstringAction.isDefined, "expected the C++ docstring action")
                        val edit =
                          docstringAction.get.selectDynamic("edit")
                            .asInstanceOf[vscode.WorkspaceEdit]
                        vscode.workspace.applyEdit(edit).toFuture.map { applied =>
                          assert(applied, "expected the docstring edit to apply")
                          val docstring =
                            "/**\n * \n */\nint pioScalaClangdUse"
                          assert(
                            document.getText().contains(docstring),
                            "expected a basic docstring above the function"
                          )
                        }
                      }
                      .flatMap { _ =>
                    val identifier = "pioScalaClangdTarget"
                    val position =
                      document.positionAt(document.getText().lastIndexOf(identifier))
                    waitForDefinition(document.uri, position, attemptsRemaining = 60).map {
                      locations =>
                        assert(
                          locations.nonEmpty,
                          "clangd did not return a definition location for pioScalaClangdTarget"
                        )
                        val location = locations(0)
                        val targetUri =
                          if (js.typeOf(location.selectDynamic("targetUri")) != "undefined")
                            location.selectDynamic("targetUri")
                          else location.selectDynamic("uri")
                        assertEquals(
                          pathMod.normalize(targetUri.selectDynamic("fsPath").asInstanceOf[String]),
                          pathMod.normalize(headerPath)
                        )
                    }
                    }
                  }
                }
            }
          }

      withCleanup(work, projectDir, previousArguments)
    }
  }

  private def runClangdCheck(
      projectDir: String,
      report: pioClangd.ImportReport,
      sourceFile: String = "src/main.cpp"
  ): Future[(Int, String)] = {
    val completed = Promise[(Int, String)]()
    val output = new StringBuilder
    val arguments = Seq(
      s"--check=$sourceFile",
      s"--compile-commands-dir=${pathMod.dirname(report.processedDatabasePath)}",
      s"--query-driver=${report.queryDrivers.mkString(",")}",
      "--log=verbose"
    )
    val child = nodeProcess.spawn("clangd", arguments.toJSArray, projectDir)
    child.stdout
      .setEncoding(BufferEncoding.utf8)
      .on("data", chunk => output.append(chunk.asInstanceOf[String]))
    child.stderr
      .setEncoding(BufferEncoding.utf8)
      .on("data", chunk => output.append(chunk.asInstanceOf[String]))
    child.on(
      "error",
      error => completed.tryFailure(new IllegalStateException(s"Could not start clangd: $error"))
    )
    child.on(
      "close",
      { code =>
        val exitCode =
          if (js.typeOf(code) == "number") code.asInstanceOf[Double].toInt
          else 1
        completed.trySuccess((exitCode, output.toString))
      }
    )
    completed.future
  }

  private def waitForDefinition(
      uri: vscode.Uri,
      position: vscode.Position,
      attemptsRemaining: Int
  ): Future[js.Array[js.Dynamic]] =
    vscode.commands
      .executeCommand[js.Array[js.Dynamic]](
        "vscode.executeDefinitionProvider",
        uri,
        position
      )
      .toFuture
      .flatMap { locations =>
        if (locations.nonEmpty || attemptsRemaining == 0) Future.successful(locations)
        else {
          val delay = Promise[Unit]()
          setTimeout(100)(delay.trySuccess(()))
          delay.future.flatMap(_ => waitForDefinition(uri, position, attemptsRemaining - 1))
        }
      }

  private def clangdWorkspaceArguments: Option[Seq[String]] = {
    val config = vscode.workspace.getConfiguration("clangd").asInstanceOf[js.Dynamic]
    val inspection = config.applyDynamic("inspect")("arguments")
    val workspaceValue = inspection.selectDynamic("workspaceValue")
    if (js.typeOf(workspaceValue) == "undefined") None
    else Some(workspaceValue.asInstanceOf[js.Array[String]].iterator.toSeq)
  }

  private def withCleanup(
      work: Future[Unit],
      projectDir: String,
      previousArguments: Option[Seq[String]]
  ): Future[Unit] =
    work.transformWith {
      case scala.util.Success(_)     => cleanup(projectDir, previousArguments)
      case scala.util.Failure(error) =>
        cleanup(projectDir, previousArguments)
          .transformWith(_ => Future.failed(error))
    }

  private def cleanup(
      projectDir: String,
      previousArguments: Option[Seq[String]]
  ): Future[Unit] =
    restoreClangdWorkspaceArguments(previousArguments).transformWith {
      case scala.util.Success(_) =>
        Future {
          removeTemporaryProject(projectDir)
        }
      case scala.util.Failure(error) =>
        removeTemporaryProject(projectDir)
        Future.failed(error)
    }

  private def restoreClangdWorkspaceArguments(
      previousArguments: Option[Seq[String]]
  ): Future[Unit] = {
    val config = vscode.workspace.getConfiguration("clangd").asInstanceOf[js.Dynamic]
    val value: js.Any =
      previousArguments
        .map(_.toJSArray.asInstanceOf[js.Any])
        .getOrElse(js.undefined.asInstanceOf[js.Any])
    config
      .applyDynamic("update")(
        "arguments",
        value,
        vscode.ConfigurationTarget.Workspace
      )
      .asInstanceOf[js.Promise[js.Any]]
      .toFuture
      .map(_ => ())
  }

  private def removeTemporaryProject(projectDir: String): Unit =
    nodeColonfsMod.lstatSync(projectDir).toOption.foreach { stat =>
      if (stat.isDirectory()) {
        nodeColonfsMod
          .readdirSync(projectDir)
          .asInstanceOf[js.Array[String]]
          .iterator
          .foreach(name => removeTemporaryProject(pathMod.join(projectDir, name)))
        nodeColonfsMod.rmdirSync(projectDir)
      } else nodeColonfsMod.unlinkSync(projectDir)
    }

  private def clangdExistsOnPath: Boolean = {
    val process = js.Dynamic.global.process
    val platform = process.platform.asInstanceOf[String]
    val pathValue = process.env.PATH
    if (js.typeOf(pathValue) != "string") false
    else {
      val executable = if (platform == "win32") "clangd.exe" else "clangd"
      val separator = if (platform == "win32") ";" else ":"
      pathValue
        .asInstanceOf[String]
        .split(separator)
        .exists(directory =>
          directory.nonEmpty && nodeColonfsMod.existsSync(pathMod.join(directory, executable))
        )
    }
  }
}
