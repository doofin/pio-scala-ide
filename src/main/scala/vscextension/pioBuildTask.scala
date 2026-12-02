package vscextension

import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

object pioBuildTask {
  private val taskType = "pio-scala-build"
  private val problemMatcher = "$pio-scala-gcc"

  def create(projectDir: String): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition(taskType),
      scope = vscode.TaskScope.Workspace,
      name = s"Build PlatformIO Project: ${pathMod.basename(projectDir)}",
      source = "pio-scala",
      execution = pio.runPio(Seq("run"), projectDir),
      problemMatchers = js.Array(problemMatcher)
    )

  def run(projectDir: String): Unit = {
    val task = create(projectDir)
    runAndFocusFirstError(task, projectDir).failed.foreach { error =>
      vscode.window.showErrorMessage(s"${task.name}: $error")
    }
  }

  private[vscextension] def runAndFocusFirstError(
      task: vscode.Task,
      projectDir: String
  ): Future[Unit] = {
    val taskEnded = scala.concurrent.Promise[Unit]()
    var subscription: Option[vscode.Disposable] = None

    subscription = Some(
      vscode.tasks.onDidEndTaskProcess(
        event => {
          if (event.execution.task.name == task.name) {
            taskEnded.trySuccess(())
          }
        },
        js.undefined,
        js.undefined
      )
    )

    vscode.tasks
      .executeTask(task)
      .toFuture
      .flatMap(_ => taskEnded.future)
      .flatMap(_ => focusFirstError(projectDir))
      .andThen { case _ => subscription.foreach(_.dispose()) }
  }

  private def focusFirstError(projectDir: String): Future[Unit] =
    firstError(projectDir) match {
      case Some((uri, diagnostic)) =>
        vscode.workspace
          .openTextDocument(uri)
          .toFuture
          .flatMap(vscode.window.showTextDocument(_).toFuture)
          .map { editor =>
            val position = diagnostic.range.start
            editor.selection = new vscode.Selection(position, position)
            editor.revealRange(diagnostic.range)
            ()
          }
      case None => Future.successful(())
    }

  private def firstError(
      projectDir: String
  ): Option[(vscode.Uri, vscode.Diagnostic)] = {
    val projectErrors = vscode.languages.getDiagnostics().iterator.flatMap { entry =>
      val uri = entry._1
      val relativePath = pathMod.relative(projectDir, uri.fsPath)
      val isInProject =
        !pathMod.isAbsolute(relativePath) &&
          relativePath != ".." &&
          !relativePath.startsWith(s"..${pathMod.sep}")

      entry._2.iterator
        .filter { diagnostic =>
          diagnostic.severity == vscode.DiagnosticSeverity.Error &&
          diagnostic.source.toOption.contains("pio-scala") &&
          isInProject
        }
        .map(uri -> _)
    }

    projectErrors.take(1).toList.headOption
  }
}
