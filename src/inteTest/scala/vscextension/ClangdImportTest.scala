package vscextension

import munit.FunSuite
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.{nodeColonfsMod, pathMod}
import typings.vscode.mod as vscode
import vscextension.io.fileIO
import vscextension.io.process as nodeProcess
import vscextension.facade.vscodeUtils.consoleLog

class ClangdImportTest extends FunSuite {
  test("normalizes compilation commands and adds uncovered project files") {
    val projectDir = "/tmp/pio-clangd-fixture"
    val sourceFile = pathMod.join(projectDir, "src", "main.cpp")
    val headerFile = pathMod.join(projectDir, "include", "board.hpp")
    val raw =
      """[{"directory":"/tmp/pio-clangd-fixture","file":"src/main.cpp","command":"arm-none-eabi-g++ -I\"include files\" -isystem sys -c src/main.cpp -o build/main.o"}]"""

    val processed = CompilationDatabaseProcessor.process(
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
    assertEquals(processed.queryDrivers, Seq("/pio/packages/toolchain/bin/arm-none-eabi-g++"))
  }

  test("runs PlatformIO compiledb and writes clangd-ready output") {
    val projectDir =
      pathMod.join(vscode.workspace.rootPath.get, "src-ref", "32f401")
    val sourcePath = pathMod.join(projectDir, "compile_commands.json")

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

  test("invokes clangd against the processed compilation database") {
    if (!clangdExistsOnPath) {
      js.Dynamic.global.console.log(
        "Skipped clangd database integration test: clangd was not found on PATH."
      )
      Future.successful(())
    } else {
      val projectDir =
        pathMod.join(vscode.workspace.rootPath.get, "src-ref", "32f401")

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

  private def runClangdCheck(
      projectDir: String,
      report: pioClangd.ImportReport
  ): Future[(Int, String)] = {
    val completed = Promise[(Int, String)]()
    val output = new StringBuilder
    val arguments = Seq(
      "--check=src/main.cpp",
      s"--compile-commands-dir=${pathMod.dirname(report.processedDatabasePath)}",
      s"--query-driver=${report.queryDrivers.mkString(",")}",
      "--log=verbose"
    )
    val child = nodeProcess.spawn("clangd", arguments.toJSArray, projectDir)
    child.stdout.setEncoding("utf8").on("data", chunk => output.append(chunk.asInstanceOf[String]))
    child.stderr.setEncoding("utf8").on("data", chunk => output.append(chunk.asInstanceOf[String]))
    child.on(
      "error",
      error => completed.tryFailure(new IllegalStateException(s"Could not start clangd: $error"))
    )
    child.on(
      "close",
      (code, _) => {
        val exitCode =
          if (js.typeOf(code) == "number") code.asInstanceOf[Double].toInt
          else 1
        completed.trySuccess((exitCode, output.toString))
      }
    )
    completed.future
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
