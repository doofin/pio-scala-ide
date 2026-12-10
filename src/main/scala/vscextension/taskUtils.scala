package vscextension

import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.js
import scala.scalajs.js.Thenable.Implicits._

import typings.vscode.mod as vscode

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js

object taskUtils {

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
}
