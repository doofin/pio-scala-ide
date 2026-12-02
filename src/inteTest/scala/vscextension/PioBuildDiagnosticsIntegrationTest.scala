package vscextension

import scala.concurrent.ExecutionContext.Implicits.global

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

    pioBuildTask.runAndFocusFirstError(task, projectDir).map { _ =>
      val diagnostics = vscode.languages
        .getDiagnostics(sourceUri)
        .iterator
        .toSeq
      val error = diagnostics.find(_.message.contains("'aa' was not declared"))

      assert(error.isDefined, "Expected the compiler error in VS Code diagnostics")
      assertEquals(error.get.range.start.line.toInt, 20)
      assertEquals(error.get.range.start.character.toInt, 1)
      val editor = vscode.window.activeTextEditor.get
      assertEquals(editor.document.uri.fsPath, sourceUri.fsPath)
      assertEquals(editor.selection.active.line.toInt, 20)
      assertEquals(editor.selection.active.character.toInt, 1)
    }
  }
}
