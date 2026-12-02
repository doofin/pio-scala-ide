package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Promise
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode
import munit.FunSuite

class PioBuildDiagnosticsIntegrationTest extends FunSuite {
  test("publishes the PlatformIO compiler error at its source location") {
    val projectDir =
      pathMod.join(
        vscode.workspace.rootPath.get,
        "src-ref",
        "32f401-err"
      )
    val sourceUri =
      vscode.Uri.file(pathMod.join(projectDir, "src", "main.cpp"))
    val task = pioBuildTask.create(projectDir)
    val taskEnded = Promise[Int]()

    val subscription = vscode.tasks.onDidEndTaskProcess(
      event => {
        if (event.execution.task.name == task.name) {
          taskEnded.trySuccess(event.exitCode.map(_.toInt).getOrElse(-1))
        }
      },
      js.undefined,
      js.undefined
    )

    vscode.tasks
      .executeTask(task)
      .toFuture
      .flatMap(_ => taskEnded.future)
      .map { exitCode =>
        assert(exitCode != 0, "The fixture build is expected to fail")

        val diagnostics = vscode.languages
          .getDiagnostics(sourceUri)
          .iterator
          .toSeq
        val error = diagnostics.find(_.message.contains("'aa' was not declared"))

        assert(error.isDefined, "Expected the compiler error in VS Code diagnostics")
        assertEquals(error.get.range.start.line.toInt, 20)
        assertEquals(error.get.range.start.character.toInt, 1)
      }
      .andThen { case _ => subscription.dispose() }
  }
}
