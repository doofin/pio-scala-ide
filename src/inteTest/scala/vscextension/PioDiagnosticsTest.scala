package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.timers.setTimeout

import typings.node.{nodeColonfsMod, osMod, pathMod}
import typings.vscode.mod as vscode
import munit.FunSuite

import com.ecofunctor.vsc.io.{process => nodeProcess, *}
import com.ecofunctor.vsc.facade.vscodeUtils.*

private[vscextension] object IntegrationTestResources {
  def project(name: String): String =
    pathMod.join(vscode.workspace.rootPath.get, "..", "..", "test-res", name)
}

class PioTaskProgressTest extends FunSuite {
  test("keeps progress active until the task process exits") {
    val projectDir = IntegrationTestResources.project("32f401-err")
    val task = pioTasks.taskPioBuild(projectDir)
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
        val projectDir = IntegrationTestResources.project("32f401-err")

        val task = pioTasks.taskUploadAndMonitor(projectDir, "blackpill_f401ce")

        pioTasks
          .runAndFocusError(task, projectDir)
          .map { _ =>
            val editor = vscode.window.activeTextEditor.toOption
            assert(editor.isDefined, "expected the compiler error file to open")

            val sourcePath = s"$projectDir/src/main.cpp"
            assertEquals(
              editor.get.document.uri.fsPath,
              sourcePath,
              s"should focus to err $sourcePath"
            )

          }
          .toJSPromise
      }

      test("problem matcher can match errors") { () =>
        // TODO: simply verify that the problem matcher can match errors
        pio.mProblemMatchers

        Future(()).toJSPromise
      }

      test("publishes the PlatformIO compiler error at its source location") { () =>
        val projectDir = IntegrationTestResources.project("32f401-err")
        val sourceUri =
          vscode.Uri.file(pathMod.join(projectDir, "src", "main.cpp"))
        val task = pioTasks.taskPioBuild(projectDir)

        pioTasks
          .runAndFocusError(task, projectDir)
          .map { _ =>
            val diagnostics = vscode.languages
              .getDiagnostics(sourceUri)
              .iterator
              .filter(_.source.toOption.contains("pio-scala"))
              .toSeq
            val error =
              diagnostics.find(_.message.contains("was not declared"))
            val availableDiagnostics = vscode.languages
              .getDiagnostics()
              .iterator
              .flatMap { entry =>
                entry._2.iterator
                  .filter(_.source.toOption.contains("pio-scala"))
                  .map(diagnostic => s"${entry._1.fsPath}: ${diagnostic.message}")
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
