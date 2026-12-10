package vscextension

import scala.concurrent.Future
import scala.concurrent.Promise
import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod
import typings.vscode.mod as vscode
import vscextension.facade.vscodeUtils
import typings.node.global.console
import vscextension.facade.vscodeUtils.consoleLog

object pioTasks {
  private val taskType = "pio-scala-build"

  /** creates a pio run task for the specified project directory
    *
    * @param projectDir
    *   The root directory of the PlatformIO project.
    * @return
    *   A VS Code task
    */
  def taskPioRun(projectDir: String): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition(taskType),
      scope = vscode.TaskScope.Workspace,
      name = s"Build PlatformIO Project: ${pathMod.basename(projectDir)}",
      source = "pio-scala",
      execution = pio.runPio(Seq("run"), projectDir)
    )

  /** run a PlatformIO task and focus the first error if it occurs
    *
    * @param task
    *   The PlatformIO task to run, likely created with `taskPioRun`.
    * @param projectDir
    * @return
    *   A future that completes with the task process end event once the task finishes and the first
    *   error is focused.
    */
  def runAndFocusError(
      task: vscode.Task,
      projectDir: String
  ): Future[vscode.TaskProcessEndEvent] = {
    val focuser = new PioTaskErrorFocuser(projectDir)
    focuser.startListenErr()

    runTasksWithProgress(Seq(task), task.name).flatMap { resultSeq =>
      val result = resultSeq.head
      if (result.exitCode.toOption.contains(0)) {
        focuser.dispose()
        Future.successful(result)
      } else {
        focuser.focusExistingError()
        focuser
          .waitAfterTaskEnd()
          .map(_ => result)
      }
    }
  }

  def runTasksWithProgress(
      tasks: Seq[vscode.Task],
      title: String
  ): Future[Seq[vscode.TaskProcessEndEvent]] = {
    val options = vscode
      .ProgressOptions(vscode.ProgressLocation.Notification)
      .setLocation(vscode.ProgressLocation.Notification)
      .setTitle(title)
      .setCancellable(true)

    vscode.window
      .withProgress[Seq[vscode.TaskProcessEndEvent]](
        options,
        (_, token) =>
          executeTasks(tasks, token).toJSPromise
            .asInstanceOf[typings.std.PromiseLike[Seq[vscode.TaskProcessEndEvent]]]
      )
      .toFuture
  }

  private def executeTasks(
      remaining: Seq[vscode.Task],
      token: vscode.CancellationToken,
      completed: Seq[vscode.TaskProcessEndEvent] = Seq.empty
  ): Future[Seq[vscode.TaskProcessEndEvent]] =
    remaining match {
      case Seq()        => Future.successful(completed)
      case task +: next =>
        executeTaskAndWait(task, token).flatMap { result =>
          val allCompleted = completed :+ result
          if (result.exitCode.toOption.contains(0))
            executeTasks(next, token, allCompleted)
          else Future.successful(allCompleted)
        }
    }

  private def executeTaskAndWait(
      task: vscode.Task,
      token: vscode.CancellationToken
  ): Future[vscode.TaskProcessEndEvent] = {
    val processEnded = Promise[vscode.TaskProcessEndEvent]()
    var execution: Option[vscode.TaskExecution] = None
    var pendingEnd: Option[vscode.TaskProcessEndEvent] = None
    var cancellationRequested = false

    val processSubscription = vscode.tasks.onDidEndTaskProcess(
      event => {
        execution match {
          case Some(active) if event.execution == active =>
            processEnded.trySuccess(event)
          case None if event.execution.task.name == task.name =>
            pendingEnd = Some(event)
          case _ => ()
        }
      },
      js.undefined,
      js.undefined
    )
    val cancellationSubscription = token.onCancellationRequested(_ => {
      cancellationRequested = true
      execution.foreach(_.terminate())
    })

    vscode.tasks
      .executeTask(task)
      .toFuture
      .flatMap { active =>
        execution = Some(active)
        if (cancellationRequested) active.terminate()
        pendingEnd.filter(_.execution == active).foreach(processEnded.trySuccess)
        processEnded.future
      }
      .andThen { case _ =>
        processSubscription.dispose()
        cancellationSubscription.dispose()
      }
  }

  /** Focuses the first compiler error in the given PlatformIO project.
    *
    * @param projectDir
    *   The root directory of the PlatformIO project.
    * @return
    *   A Future that completes when the first error has been focused, or immediately if no errors
    *   are found.
    */
  def focusFirstError(projectDir: String): Future[Unit] =
    getErrors(projectDir).headOption match {
      case Some((uri, diagnostic)) =>
        focusEditor(uri, diagnostic.range)
      case None => Future.successful(())
    }

  /** open and focus to the document
    *
    * This is a bit problematic that it may only work at 2nd attempt
    *
    * @param uri
    *   The range within the document to focus.
    * @return
    *   A Future that completes when the editor has been focused.
    */
  def focusEditor(uri: vscode.Uri, range: vscode.Range) = {
    vscodeUtils.showMessageAndLog(s"Focusing editor for $uri")
    vscode.workspace
      .openTextDocument(uri)
      .toFuture
      .flatMap { doc =>
        val opts = vscode
          .TextDocumentShowOptions()
          .setPreview(false)
          .setViewColumn(vscode.ViewColumn.Active)
          .setPreserveFocus(false)
        vscode.window.showTextDocument(doc, opts).toFuture
      }
      .map { editor =>
        val selection =
          new vscode.Selection(range.start, range.start)
        editor.selection = selection
        editor.revealRange(selection)
      }
  }

  /** Retrieves all errors for the given project directory.
    *
    * @param projectDir
    *   The root directory of the project.
    * @return
    *   seq of (vscode.Uri, vscode.Diagnostic)
    */
  private def getErrors(
      projectDir: String
  ): Seq[(vscode.Uri, vscode.Diagnostic)] =
    pioDiagnostics.errors(projectDir)

}

final class PioTaskErrorFocuser(projectDir: String) {
  private var subscription: Option[vscode.Disposable] = None
  private val focusCompleted = Promise[Unit]()
  private val graceCompleted = Promise[Unit]()
  private var graceStarted = false

  def completed: Future[Unit] = focusCompleted.future

  /** Starts listening for diagnostic changes to focus the first error.
    */
  def startListenErr(): Unit = {
    consoleLog(s"Starting to listen for errors in project $projectDir")
    subscription = Some(
      vscode.languages.onDidChangeDiagnostics(
        { event =>
          getFirstError(event).foreach { case (uri, diagnostic) =>
            focusToDiag(uri, diagnostic)
          }
        },
        js.undefined,
        js.undefined
      )
    )
  }

  def onTaskEnded(): Unit =
    if (!graceStarted) {
      graceStarted = true
      scala.scalajs.js.timers.setTimeout(1500) {
        dispose()
        graceCompleted.trySuccess(())
      }
    }

  def waitAfterTaskEnd(): Future[Unit] = {
    onTaskEnded()
    Future.firstCompletedOf(Seq(focusCompleted.future, graceCompleted.future))
  }

  def dispose(): Unit = {
    consoleLog(s"Disposing error focuser for project $projectDir")
    subscription.foreach(_.dispose())
    subscription = None
  }

  def focusExistingError(): Unit =
    pioDiagnostics.errors(projectDir).headOption.foreach { case (uri, diagnostic) =>
      focusToDiag(uri, diagnostic)
    }

  /** Focuses the editor to the specified diagnostic.
    */
  def focusToDiag(uri: vscode.Uri, diagnostic: vscode.Diagnostic): Unit = {
    pioTasks
      .focusEditor(uri, diagnostic.range)
      .onComplete { result =>
        focusCompleted.tryComplete(result)
        dispose()
      }
  }

  /** get the first error from the diagnostic change event
    *
    * @param event
    * @return
    */
  private def getFirstError(
      event: vscode.DiagnosticChangeEvent
  ): Option[(vscode.Uri, vscode.Diagnostic)] = {
    val errs =
      event.uris.toSeq
        .filter(uri => isInProject(uri.fsPath))
        .flatMap { uri =>
          vscode.languages
            .getDiagnostics(uri)
            .iterator
            .filter { dg =>
              dg.severity == vscode.DiagnosticSeverity.Error &&
              dg.source.toOption.contains("pio-scala")
            }
            .map(uri -> _)
        }

    errs.headOption
  }

  private def isInProject(path: String): Boolean = {
    val relativePath = pathMod.relative(projectDir, path)
    !pathMod.isAbsolute(relativePath) &&
    relativePath != ".." &&
    !relativePath.startsWith(s"..${pathMod.sep}")
  }
}
