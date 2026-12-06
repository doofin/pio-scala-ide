package vscextension

import scala.collection.mutable
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod
import typings.vscode.mod as vscode
import vscextension.facade.vscodeUtils.*

object pioDiagnostics {
  private var collection: Option[vscode.DiagnosticCollection] = None
  private val diagnosticsByProject =
    mutable.Map.empty[String, mutable.LinkedHashMap[String, Vector[vscode.Diagnostic]]]
  private val activeRuns = mutable.Map.empty[String, Long]
  private var nextRunId = 0L

  def register(context: vscode.ExtensionContext): Unit = {
    val diagnosticCollection = getOrCreateCollection()
    context.pushDisposable(diagnosticCollection.asInstanceOf[vscode.Disposable])
  }

  def startRun(projectDir: String): PioDiagnosticParser = {
    val diagnosticCollection = getOrCreateCollection()
    nextRunId += 1
    val runId = nextRunId
    activeRuns.update(projectDir, runId)

    diagnosticsByProject
      .remove(projectDir)
      .foreach(_.keysIterator.foreach(path => diagnosticCollection.delete(vscode.Uri.file(path))))

    val projectDiagnostics =
      mutable.LinkedHashMap.empty[String, Vector[vscode.Diagnostic]]
    diagnosticsByProject.update(projectDir, projectDiagnostics)

    new PioDiagnosticParser(
      projectDir,
      (uri, diagnostic) => {
        if (activeRuns.get(projectDir).contains(runId)) {
          val updated =
            projectDiagnostics.getOrElse(uri.fsPath, Vector.empty) :+ diagnostic
          projectDiagnostics.update(uri.fsPath, updated)
          diagnosticCollection.set(uri, updated.toJSArray)
        }
      }
    )
  }

  private def getOrCreateCollection(): vscode.DiagnosticCollection =
    collection.getOrElse {
      val diagnosticCollection =
        vscode.languages.createDiagnosticCollection("pio-scala")
      collection = Some(diagnosticCollection)
      diagnosticCollection
    }

  def errors(projectDir: String): Seq[(vscode.Uri, vscode.Diagnostic)] =
    diagnosticsByProject
      .get(projectDir)
      .toSeq
      .flatMap(_.iterator)
      .flatMap { case (path, diagnostics) =>
        val relativePath = pathMod.relative(projectDir, path)
        val isInProject =
          !pathMod.isAbsolute(relativePath) &&
            relativePath != ".." &&
            !relativePath.startsWith(s"..${pathMod.sep}")

        if (isInProject)
          diagnostics.iterator
            .filter(_.severity == vscode.DiagnosticSeverity.Error)
            .map(vscode.Uri.file(path) -> _)
        else Iterator.empty
      }
      .toSeq
}
