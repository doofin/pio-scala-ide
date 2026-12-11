package vscextension

import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.js
import scala.scalajs.js.Thenable.Implicits._
import scala.scalajs.js.JSConverters.*

import typings.vscode.mod as vscode

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import com.ecofunctor.vsc.facade.vscodeUtils

object vscUtils {

  private def taskEqu(a: vscode.Task, b: vscode.Task): Boolean = {
    a.name == b.name && a.definition.`type` == b.definition.`type`
  }

  private def stopSameTask(task: vscode.Task)(using ExecutionContext): Future[Unit] = {
    val terminations: Seq[Future[js.Any]] =
      vscode.tasks.taskExecutions
        .filter(exec => taskEqu(exec.task, task))
        .toSeq
        .map(x => Future(x.terminate()))

    Future.sequence(terminations).map(_ => ())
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

  def executeTasks(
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

  def executeTaskAndWait(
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
    val cancellationSubscription = token.onCancellationRequested({ _ =>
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

  /** Starts the specified task after terminating any matching running tasks.
    *
    * @param task
    * @param startCb
    *   Callback function to be invoked after the task has started.
    */
  def startTask(task: vscode.Task, startCb: () => Unit)(using ExecutionContext): Unit = {
    val program: Future[vscode.TaskExecution] =
      for _ <- stopSameTask(task)
      exec <- vscode.tasks.executeTask(task).toFuture
      yield exec

    program.foreach(_ => startCb())
  }

  /** open and focus to the document
    *
    * @param uri
    *   The URI of the document to open and focus.
    * @param range
    *   The range within the document to focus.
    * @return
    *   A Future that completes when the editor has been focused.
    */
  def openAndfocusDoc(uri: vscode.Uri, range: vscode.Range) = {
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
}
