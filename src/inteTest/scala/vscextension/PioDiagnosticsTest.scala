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

    pioTasks.runAndFocusError(task, projectDir).map { result =>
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
      .runAndFocusError(task, tempDirectory)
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

  test("terminates the previous monitor before starting a replacement".ignore) {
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

  private def waitForFocus(
      focuser: PioTaskErrorFocuser,
      timeoutMillis: Int
  ): Future[Unit] = {
    val timeout = Promise[Unit]()
    setTimeout(timeoutMillis) {
      val diagnostics =
        vscode.languages
          .getDiagnostics()
          .iterator
          .map { entry =>
            val messages = entry._2.iterator.map(_.message).mkString("; ")
            s"${entry._1.fsPath}: $messages"
          }
          .mkString(" | ")
      timeout.tryFailure(
        new AssertionError(s"Timed out waiting for error focus. Diagnostics: $diagnostics")
      )
    }
    Future.firstCompletedOf(Seq(focuser.completed, timeout.future))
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

        val task = pio.pioUploadAndMonitorTask(tempDirectory, "test")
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
          .runAndFocusError(task, tempDirectory)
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

      test("focuses gcc matcher errors from the combined upload and monitor task") { () =>
        val workspaceRoot = vscode.workspace.rootPath.get
        val tempDirectory =
          nodeColonfsMod
            .mkdtempSync(pathMod.join(workspaceRoot, ".pio-scala-combined-task-"))
            .toString
        val sourceDirectory = pathMod.join(tempDirectory, "src")
        nodeColonfsMod.mkdirSync(sourceDirectory)
        val sourcePath = pathMod.join(sourceDirectory, "main.cpp")
        val ttyPath = pathMod.join(tempDirectory, "stdin-is-tty")
        val compilerOutputPath = pathMod.relative(workspaceRoot, sourcePath)
        nodeColonfsMod.writeFileSync(sourcePath, "int main() {}\n")

        val task = new vscode.Task(
          taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
          scope = vscode.TaskScope.Workspace,
          name = "pio-scala combined upload monitor focus test",
          source = "pio-scala-test",
          execution = new vscode.ProcessExecution(
            "node",
            js.Array(
              "-e",
              s"require('fs').writeFileSync(process.argv[1], String(process.stdin.isTTY)); console.log('$compilerOutputPath:2:3: error: synthetic matcher failure'); setTimeout(() => {}, 1800)",
              ttyPath
            ),
            vscode.ProcessExecutionOptions().setCwd(tempDirectory)
          ),
          problemMatchers = js.Array("$pio-scala-gcc")
        )
        val errorFocuser = new PioTaskErrorFocuser(tempDirectory)
        val controller = new PioMonitorTaskController()
        val taskEnded = Promise[Unit]()
        val taskEndSubscription = vscode.tasks.onDidEndTaskProcess(
          event =>
            if (event.execution.task.name == task.name)
              taskEnded.trySuccess(()),
          js.undefined,
          js.undefined
        )

        controller
          .start(task, errorFocuser)
          .flatMap { _ =>
            waitForFocus(errorFocuser, timeoutMillis = 2500)
          }
          .map { _ =>
            val editor = vscode.window.activeTextEditor.toOption
            assert(editor.isDefined, "expected the task matcher error file to open")
            assertEquals(editor.get.document.uri.fsPath, sourcePath)
            assertEquals(editor.get.selection.start.line.toInt, 1)
            assertEquals(editor.get.selection.start.character.toInt, 2)
            assertEquals(fileIO.readFile(ttyPath), "true")
            assert(
              vscode.tasks.taskExecutions.iterator.exists(_.task.name == task.name),
              "expected the combined task to remain running while monitoring"
            )
          }
          .flatMap { _ =>
            taskEnded.future
          }
          .map(_ => ())
          .andThen { case _ =>
            taskEndSubscription.dispose()
            nodeColonfsMod.unlinkSync(ttyPath)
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
          .runAndFocusError(task, projectDir)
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
            val editor = vscode.window.activeTextEditor.toOption
            assert(editor.isDefined, "expected the compiler error file to be opened")
            assertEquals(editor.get.document.uri.fsPath, sourceUri.fsPath)
            assertEquals(editor.get.selection.start.line.toInt, 21)
            assertEquals(editor.get.selection.start.character.toInt, 4)
          }
          .toJSPromise
      }
    }
}
