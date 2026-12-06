package vscextension

import scala.concurrent.Future
import scala.concurrent.Promise
import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.timers.setTimeout

import typings.node.{nodeColonfsMod, pathMod}
import typings.vscode.mod as vscode
import vscextension.facade.vscodeUtils

object pioTasks {
  private val taskType = "pio-scala-build"

  // this refers to the problem matcher in package.json
  val gccProblemMatcher = "$pio-scala-gcc"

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
      execution = pio.runPio(Seq("run"), projectDir),
      problemMatchers = js.Array(gccProblemMatcher)
    )

  def run(projectDir: String): Unit = {
    val task = taskPioRun(projectDir)
    runAndFocusFirstError(task, projectDir).failed
      .foreach { error =>
        vscode.window.showErrorMessage(s"${task.name}: $error")
      }
  }

  def runWithProgress(task: vscode.Task): Future[vscode.TaskProcessEndEvent] = {
    runTasksWithProgress(Seq(task), task.name).map(_.head)
  }

  def runWithProgressAndFocusFirstError(
      task: vscode.Task,
      projectDir: String
  ): Future[vscode.TaskProcessEndEvent] =
    runWithProgress(task).flatMap { result =>
      val waitForDiagnostics =
        if (result.exitCode.toOption.exists(_ != 0))
          waitForProjectErrors(projectDir, attemptsRemaining = 40)
        else Future.successful(())

      waitForDiagnostics
        .flatMap(_ => focusFirstError(projectDir))
        .map(_ => result)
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
      case Seq() => Future.successful(completed)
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
    val cancellationSubscription = token.onCancellationRequested(
      _ => {
        cancellationRequested = true
        execution.foreach(_.terminate())
      }
    )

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

  def runAndFocusFirstError(
      task: vscode.Task,
      projectDir: String
  ): Future[Unit] =
    runWithProgressAndFocusFirstError(task, projectDir).map(_ => ())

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
  ) = {
    val diags = vscode.languages.getDiagnostics().toSeq
    val projectErrors =
      diags.flatMap { entry =>
        val (uri, diagnostics) = (entry._1, entry._2)
        resolveProjectUri(uri, projectDir).toSeq.flatMap { projectUri =>
          diagnostics.toSeq
            .filter { diagnostic =>
              diagnostic.severity == vscode.DiagnosticSeverity.Error &&
                diagnostic.source.toOption.contains("pio-scala")
            }
            .map(projectUri -> _)
        }
      }

    projectErrors
  }

  private def resolveProjectUri(
      uri: vscode.Uri,
      projectDir: String
  ): Option[vscode.Uri] = {
    val projectRelativePath = pathMod.relative(projectDir, uri.fsPath)
    if (isContainedPath(projectRelativePath))
      Some(uri)
    else {
      vscode.workspace.rootPath.toOption
        .map(rootPath => pathMod.relative(rootPath, uri.fsPath))
        .filter(isContainedPath)
        .map(pathMod.join(projectDir, _))
        .filter(nodeColonfsMod.existsSync)
        .map(vscode.Uri.file)
    }
  }

  private def isContainedPath(relativePath: String): Boolean =
    !pathMod.isAbsolute(relativePath) &&
      relativePath != ".." &&
      !relativePath.startsWith(s"..${pathMod.sep}")

  private def waitForProjectErrors(
      projectDir: String,
      attemptsRemaining: Int
  ): Future[Unit] =
    if (getErrors(projectDir).nonEmpty || attemptsRemaining == 0)
      Future.successful(())
    else {
      val delay = Promise[Unit]()
      setTimeout(50)(delay.trySuccess(()))
      delay.future.flatMap(_ => waitForProjectErrors(projectDir, attemptsRemaining - 1))
    }
}
