package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.timers.setTimeout
import scala.util.{Failure, Success}

import typings.node.{nodeColonfsMod, osMod, pathMod}
import typings.vscode.mod as vscode
import munit.FunSuite
import vscextension.io.fileIO

class PioTaskProgressTest extends FunSuite {
  test("keeps progress active until the task process exits") {
    val projectDir =
      pathMod.join(
        vscode.workspace.rootPath.get,
        "src-ref",
        "32f401-err"
      )
    val task = pioTasks.taskPioRun(projectDir)
    task.name = "pio-scala progress integration test"
    task.execution = new vscode.ProcessExecution(
      "node",
      js.Array("-e", "setTimeout(() => {}, 250)"),
      vscode.ProcessExecutionOptions().setCwd(projectDir)
    )

    pioTasks.runWithProgress(task).map { result =>
      assertEquals(result.exitCode.map(_.toInt).getOrElse(-1), 0)
    }
  }

  test("runs interactive process tasks with a TTY on stdin") {
    val tempDirectory =
      nodeColonfsMod
        .mkdtempSync(pathMod.join(osMod.tmpdir(), "pio-scala-monitor-tty-"))
        .toString
    val ttyResultPath = pathMod.join(tempDirectory, "stdin-is-tty")
    val task = new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-build"),
      scope = vscode.TaskScope.Workspace,
      name = "pio-scala interactive process integration test",
      source = "pio-scala-test",
      execution = new vscode.ProcessExecution(
        "node",
        js.Array(
          "-e",
          "require('fs').writeFileSync(process.argv[1], String(process.stdin.isTTY))",
          ttyResultPath
        ),
        vscode.ProcessExecutionOptions().setCwd(tempDirectory)
      )
    )

    pioTasks
      .runWithProgress(task)
      .map { result =>
        assertEquals(result.exitCode.map(_.toInt).getOrElse(-1), 0)
        assertEquals(fileIO.readFile(ttyResultPath), "true")
      }
      .andThen { case _ =>
        if (nodeColonfsMod.existsSync(ttyResultPath))
          nodeColonfsMod.unlinkSync(ttyResultPath)
        nodeColonfsMod.rmdirSync(tempDirectory)
      }
  }

  test("terminates the previous monitor before starting a replacement") {
    val tempDirectory =
      nodeColonfsMod
        .mkdtempSync(pathMod.join(osMod.tmpdir(), "pio-scala-monitor-restart-"))
        .toString
    val controller = new PioMonitorTaskController()

    def monitorTask(name: String): vscode.Task =
      new vscode.Task(
        taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
        scope = vscode.TaskScope.Workspace,
        name = name,
        source = "pio-scala-test",
        execution = new vscode.ProcessExecution(
          "node",
          js.Array("-e", "setInterval(() => {}, 1000)"),
          vscode.ProcessExecutionOptions().setCwd(tempDirectory)
        )
      )

    val first = monitorTask("pio-scala first monitor test")
    val replacement = monitorTask("pio-scala replacement monitor test")
    val testResult =
      controller
        .start(first)
        .flatMap { _ =>
          assert(vscode.tasks.taskExecutions.iterator.exists(_.task.name == first.name))
          controller.start(replacement)
        }
        .map { _ =>
          val runningNames = vscode.tasks.taskExecutions.iterator.map(_.task.name).toSeq
          assert(!runningNames.contains(first.name), "expected the prior monitor to stop")
          assert(runningNames.contains(replacement.name), "expected the replacement monitor to run")
        }

    testResult
      .transformWith {
        case Success(_)     => controller.terminateRunning()
        case Failure(error) =>
          controller.terminateRunning().flatMap(_ => Future.failed(error))
      }
      .andThen { case _ =>
        nodeColonfsMod.rmdirSync(tempDirectory)
      }
  }
}

object PioDiagnosticsTest {
  import Mocha.*

  private def waitForCompilerDiagnostic(attemptsRemaining: Int): Future[Unit] = {
    val diagnosticPublished = vscode.languages
      .getDiagnostics()
      .iterator
      .exists(entry => entry._2.iterator.exists(_.message.contains("was not declared")))

    if (diagnosticPublished || attemptsRemaining == 0)
      Future.successful(())
    else {
      val delay = Promise[Unit]()
      setTimeout(50)(delay.trySuccess(()))
      delay.future.flatMap(_ => waitForCompilerDiagnostic(attemptsRemaining - 1))
    }
  }

  def register(): Unit =
    suite("pio diagnostics integration suite") { () =>
      test("focuses upload errors at the reported source location") { () =>
        val workspaceRoot = vscode.workspace.rootPath.get
        val tempDirectory =
          nodeColonfsMod
            .mkdtempSync(pathMod.join(workspaceRoot, ".pio-scala-upload-error-"))
            .toString
        val sourceDirectory = pathMod.join(tempDirectory, "src")
        nodeColonfsMod.mkdirSync(sourceDirectory)
        val sourcePath = pathMod.join(sourceDirectory, "main.cpp")
        nodeColonfsMod.writeFileSync(sourcePath, "int main() {}\n")

        val task = pio.pioUploadTask(tempDirectory, "test")
        task.execution = pioTaskExecution.create(
          "node",
          Seq(
            "-e",
            "console.log('src/main.cpp:2:3: error: synthetic upload failure'); process.exitCode = 1"
          ),
          tempDirectory,
          tempDirectory
        )

        pioTasks
          .runWithProgressAndFocusFirstError(task, tempDirectory)
          .map { _ =>
            val editor = vscode.window.activeTextEditor.toOption
            assert(editor.isDefined, "expected the compiler error file to open")
            assertEquals(editor.get.document.uri.fsPath, sourcePath)
            assertEquals(editor.get.selection.start.line.toInt, 1)
            assertEquals(editor.get.selection.start.character.toInt, 2)
          }
          .andThen { case _ =>
            nodeColonfsMod.unlinkSync(sourcePath)
            nodeColonfsMod.rmdirSync(sourceDirectory)
            nodeColonfsMod.rmdirSync(tempDirectory)
          }
          .toJSPromise
      }

      test("publishes the PlatformIO compiler error at its source location") { () =>
        val projectDir =
          pathMod.join(
            vscode.workspace.rootPath.get,
            "src-ref",
            "32f401-err"
          )
        val sourceUri =
          vscode.Uri.file(pathMod.join(projectDir, "src", "main.cpp"))
        val task = pioTasks.taskPioRun(projectDir)

        pioTasks
          .runWithProgressAndFocusFirstError(task, projectDir)
          .flatMap(_ => waitForCompilerDiagnostic(attemptsRemaining = 40))
          .map { _ =>
            val diagnostics = vscode.languages
              .getDiagnostics(sourceUri)
              .iterator
              .toSeq
            val error =
              diagnostics.find(_.message.contains("was not declared"))
            val availableDiagnostics = vscode.languages
              .getDiagnostics()
              .iterator
              .map { entry =>
                val messages = entry._2.iterator.map(_.message).mkString("; ")
                s"${entry._1.fsPath}: $messages"
              }
              .mkString(" | ")

            assert(
              error.isDefined,
              s"Expected compiler diagnostic at ${sourceUri.fsPath}; found: $availableDiagnostics"
            )
            val diagnostic = error.get
            assertEquals(diagnostic.range.start.line.toInt, 21, "unexpected error line")
            assertEquals(diagnostic.range.start.character.toInt, 4, "unexpected error column")
          }
          .toJSPromise
      }
    }
}
