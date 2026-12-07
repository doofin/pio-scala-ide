package vscextension

import typings.vscode.mod as vscode

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

/** the wrapper for pio commands
  */
object pio {
  private val monitorTaskController = new PioMonitorTaskController()

  /** Runs a PlatformIO command with the specified arguments and working directory.
    *
    * @param args
    *   the arguments to pass to the PlatformIO command
    * @param cwd
    *   current working directory
    * @return
    *   a ProcessExecution instance representing the PlatformIO command
    */
  def runPio(args: Seq[String], cwd: String) = {
    pioTaskExecution.pio(args, cwd)
  }

  @js.native
  trait UploadFSReq extends js.Object {
    val projectDir: String = js.native
    val environment: String = js.native
  }
  object UploadFSReq {
    def apply(projectDir: String, environment: String): UploadFSReq = {
      js.Dynamic
        .literal(
          projectDir = projectDir,
          environment = environment
        )
        .asInstanceOf[UploadFSReq]
    }
  }

  @js.native
  trait UploadAndMonitorReq extends js.Object {
    val projectDir: String = js.native
    val environment: String = js.native
  }
  object UploadAndMonitorReq {
    def apply(projectDir: String, environment: String): UploadAndMonitorReq = {
      js.Dynamic
        .literal(
          projectDir = projectDir,
          environment = environment
        )
        .asInstanceOf[UploadAndMonitorReq]
    }
  }

  val uploadCommand = pioCommands.uploadFilesystemImage

  /** Creates a VS Code task for building or writing the filesystem image based on the specified
    * parameters.
    *
    * @param projectDir
    * @param environment
    * @param isBuildOrWrite
    *   true if the task is for building the filesystem image, false if for writing it
    * @return
    */
  def pioFilesystemTask(
      projectDir: String,
      environment: String,
      isBuildOrWrite: Boolean
  ): vscode.Task = {
    val target =
      if (isBuildOrWrite)
      then "buildfs"
      else "uploadfs"

    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-filesystem"),
      scope = vscode.TaskScope.Workspace,
      name = s"buildOrWrite: $isBuildOrWrite",
      source = "pio-scala",
      execution = runPio(
        Seq("run", "--environment", environment, "--target", target),
        projectDir
      )
    )
  }

  /** Creates a VS Code task for uploading the firmware.
    *
    * @param projectDir
    * @param environment
    * @return
    */
  private[vscextension] def pioUploadTask(
      projectDir: String,
      environment: String
  ): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
      scope = vscode.TaskScope.Workspace,
      name = s"Upload: $environment",
      source = "pio-scala",
      execution = runPio(
        Seq("run", "--environment", environment, "--target", "upload"),
        projectDir
      )
    )

  private[vscextension] def pioMonitorTask(
      projectDir: String,
      environment: String
  ): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
      scope = vscode.TaskScope.Workspace,
      name = s"Monitor: $environment",
      source = "pio-scala",
      execution = new vscode.ProcessExecution(
        "pio",
        js.Array("device", "monitor", "--environment", environment),
        vscode.ProcessExecutionOptions().setCwd(projectDir)
      )
    )

  /** vsc command to upload the filesystem image
    *
    * @param argument
    */
  def uploadFSCommand(argument: Any): Unit = {
    val request = argument.asInstanceOf[UploadFSReq]
    val tasks = Seq(
      pioFilesystemTask(request.projectDir, request.environment, isBuildOrWrite = true),
      pioFilesystemTask(request.projectDir, request.environment, isBuildOrWrite = false)
    )

    pioTasks
      .runTasksWithProgress(tasks, s"Build & Write FS: ${request.environment}")
      .map { results =>
        results.lastOption.flatMap(_.exitCode.toOption).filter(_ != 0).foreach { exitCode =>
          vscode.window.showErrorMessage(
            s"${results.last.execution.task.name} failed with exit code $exitCode"
          )
        }
        ()
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(
          s"Build & Write FS: ${request.environment}: $error"
        )
      }
  }

  /** command to upload and monitor the firmware
    *
    * Uploads and monitors the firmware for the specified project and environment.
    */
  def uploadAndMonitor(argument: Any): Unit = {
    val request = argument.asInstanceOf[UploadAndMonitorReq]
    val uploadTask =
      pioUploadTask(request.projectDir, request.environment)

    val uploadAndStartMonitor =
      monitorTaskController
        .terminateRunning()
        .flatMap(_ => pioTasks.runWithProgressAndFocusFirstError(uploadTask, request.projectDir))
        .flatMap { result =>
          result.exitCode.toOption match {
            case Some(0) =>
              monitorTaskController
                .start(pioMonitorTask(request.projectDir, request.environment))
                .map { _ =>
                  vscode.window.showInformationMessage(
                    s"Upload & Monitor: ${request.environment} upload succeeded; serial monitor started"
                  )
                  ()
                }
            case exitCode =>
              val reason = exitCode.fold("no successful exit code")(code => s"exit code $code")
              vscode.window.showErrorMessage(
                s"Upload & Monitor: ${request.environment} upload failed ($reason)"
              )
              Future.successful(())
          }
        }

    uploadAndStartMonitor.failed
      .foreach { error =>
        vscode.window.showErrorMessage(
          s"Upload & Monitor: ${request.environment}: $error"
        )
      }
  }

}

private[vscextension] final class PioMonitorTaskController {
  private final case class RunningTask(
      execution: vscode.TaskExecution,
      ended: Future[Unit],
      endSubscriptions: Seq[vscode.Disposable]
  )

  private var runningTask: Option[RunningTask] = None

  def terminateRunning(): Future[Unit] =
    runningTask match {
      case None =>
        Future.successful(())
      case Some(running) if !isRunning(running.execution) =>
        clear(running.execution)
        Future.successful(())
      case Some(running) =>
        running.execution.terminate()
        running.ended.map { _ =>
          clear(running.execution)
          ()
        }
    }

  def start(task: vscode.Task): Future[Unit] =
    terminateRunning().flatMap { _ =>
      vscode.tasks.executeTask(task).toFuture.map { execution =>
        val ended = Promise[Unit]()
        val processEndSubscription = vscode.tasks.onDidEndTaskProcess(
          event =>
            if (event.execution == execution)
              ended.trySuccess(()),
          js.undefined,
          js.undefined
        )
        val taskEndSubscription = vscode.tasks.onDidEndTask(
          event =>
            if (event.execution == execution)
              ended.trySuccess(()),
          js.undefined,
          js.undefined
        )
        runningTask = Some(
          RunningTask(
            execution,
            ended.future,
            Seq(processEndSubscription, taskEndSubscription)
          )
        )
        if (!isRunning(execution)) ended.trySuccess(())
        ended.future.foreach(_ => clear(execution))
        ()
      }
    }

  private def isRunning(execution: vscode.TaskExecution): Boolean =
    vscode.tasks.taskExecutions.iterator.exists(_ == execution)

  private def clear(execution: vscode.TaskExecution): Unit =
    runningTask match {
      case Some(running) if running.execution == execution =>
        runningTask = None
        running.endSubscriptions.foreach(_.dispose())
      case _ => ()
    }
}
