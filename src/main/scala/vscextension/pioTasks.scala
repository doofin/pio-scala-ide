package vscextension

import typings.node.pathMod
import typings.vscode.mod as vscode

import vscextension.PioTaskDiagnostics.getErrorsInProject
import com.ecofunctor.vsc.facade.vscodeUtils.consoleLog

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import pio.*

object pioTasks {

  /** A VS Code task for building or writing the filesystem image
    *
    * @param isBuildOrWrite
    *   true if the task is for building the filesystem image, false if for writing it
    * @return
    */
  def taskFilesystem(
      projectDir: String,
      environment: String,
      isBuildOrWrite: Boolean
  ): vscode.Task = {
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-filesystem"),
      scope = vscode.TaskScope.Workspace,
      name = s"buildOrWrite: $isBuildOrWrite",
      source = mName,
      execution = runFilesystem(environment, projectDir, isBuildOrWrite),
      problemMatchers = mProblemMatchers
    )
  }

  /** Creates a VS Code task for uploading the firmware.
    *
    * @param projectDir
    * @param environment
    * @return
    */
  def taskUploadAndMonitor(
      projectDir: String,
      environment: String
  ): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
      scope = vscode.TaskScope.Workspace,
      name = s"Upload & Monitor: $environment",
      source = mName,
      execution = runUploadAndMonitor(environment, projectDir),
      problemMatchers = mProblemMatchers
    )

  /** creates a pio run task for the specified project directory
    */
  def taskPioBuild(projectDir: String): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-build"),
      scope = vscode.TaskScope.Workspace,
      name = s"Build PlatformIO Project: ${pathMod.basename(projectDir)}",
      source = pio.mName,
      execution = pio.runBuild(projectDir),
      problemMatchers = pio.mProblemMatchers
    )

  def taskDeviceMonitor(projectDir: String): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-monitor"),
      scope = vscode.TaskScope.Workspace,
      name = "PlatformIO Device Monitor",
      source = pio.mName,
      execution = pio.runPio(Seq("device", "monitor"), projectDir)
    )

  /** run a PlatformIO task and focus the first error if it occurs
    *
    * @return
    *   A future that completes with the task process
    */
  def runAndFocusError(
      task: vscode.Task,
      projectDir: String
  ): Future[vscode.TaskProcessEndEvent] = {
    val focuser = new PioTaskErrorFocuser(projectDir)
    focuser.startListenErr()

    vscUtils.runTasksWithProgress(Seq(task), task.name).flatMap { resultSeq =>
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

}

object PioTaskDiagnostics {
  def getErrorsInProject(projectDir: String): Seq[(vscode.Uri, vscode.Diagnostic)] =
    vscode.languages
      .getDiagnostics()
      .toSeq
      .flatMap { x =>
        val (uri, diags) = (x._1, x._2)
        if (isInProject(projectDir, uri.fsPath))
        then diags.toSeq
          .filter(isPioError)
          .map(x => (uri, x))
        else Seq.empty
      }

  private def isPioError(diagnostic: vscode.Diagnostic): Boolean =
    diagnostic.severity == vscode.DiagnosticSeverity.Error &&
      diagnostic.source.toOption.contains(pio.mName)

  private def isInProject(projectDir: String, path: String): Boolean = {
    val relativePath = pathMod.relative(projectDir, path)
    !pathMod.isAbsolute(relativePath) &&
    relativePath != ".." &&
    !relativePath.startsWith(s"..${pathMod.sep}")
  }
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
        { _ =>
          getErrorsInProject(projectDir).headOption.foreach { case (uri, diagnostic) =>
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
    PioTaskDiagnostics.getErrorsInProject(projectDir).headOption.foreach { case (uri, diagnostic) =>
      focusToDiag(uri, diagnostic)
    }

  /** Focuses the editor to the specified diagnostic.
    */
  def focusToDiag(uri: vscode.Uri, diagnostic: vscode.Diagnostic): Unit = {
    vscUtils
      .openAndfocusDoc(uri, diagnostic.range)
      .onComplete { result =>
        focusCompleted.tryComplete(result)
        dispose()
      }
  }

}
