package vscextension

import typings.vscode.mod as vscode

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.scalajs.js
import vscextension.pioTasks.runAndFocusError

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
  private[vscextension] def pioUploadAndMonitorTask(
      projectDir: String,
      environment: String
  ): vscode.Task =
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
      scope = vscode.TaskScope.Workspace,
      name = s"Upload & Monitor: $environment",
      source = "pio-scala",
      execution = new vscode.ProcessExecution(
        "pio",
        js.Array("run", "-e", environment, "-t", "upload", "-t", "monitor"),
        vscode.ProcessExecutionOptions().setCwd(projectDir)
      ),
      problemMatchers = js.Array("$gcc")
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
    val task = pioUploadAndMonitorTask(request.projectDir, request.environment)

    runAndFocusError(task, request.projectDir)

    val errorFocuser = new PioTaskErrorFocuser(request.projectDir)

    monitorTaskController
      .start(task, errorFocuser)
      .map { _ =>
        vscode.window.showInformationMessage(
          s"Upload & Monitor: ${request.environment} started"
        )
        ()
      }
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
  private var errorFocuser: Option[PioTaskErrorFocuser] = None

  def terminateRunning(): Future[Unit] =
    runningTask match {
      case None =>
        Future.successful(())
      case Some(running) if !isRunning(running.execution) =>
        clear(running.execution)
        Future.successful(())
      case Some(running) =>
        currentExecution(running.execution.task.name) match {
          case Some(active) =>
            active.terminate()
            running.ended.map { _ =>
              clear(running.execution)
              ()
            }
          case None =>
            clear(running.execution)
            Future.successful(())
        }
    }

  def start(task: vscode.Task): Future[Unit] =
    startTask(task, None)

  def start(task: vscode.Task, focuser: PioTaskErrorFocuser): Future[Unit] =
    startTask(task, Some(focuser))

  private def startTask(
      task: vscode.Task,
      focuser: Option[PioTaskErrorFocuser]
  ): Future[Unit] =
    terminateRunning().flatMap { _ =>
      errorFocuser.foreach(_.dispose())
      errorFocuser = focuser
      focuser.foreach(_.start())

      val ended = Promise[Unit]()
      var execution: Option[vscode.TaskExecution] = None
      var startedExecution: Option[vscode.TaskExecution] = None
      var endedBeforeExecution = false
      var taskEnded = false

      def finishTask(): Unit =
        if (!taskEnded) {
          taskEnded = true
          focuser.foreach(_.onTaskEnded())
          ended.trySuccess(())
        }

      def isThisTask(active: vscode.TaskExecution): Boolean =
        active.task.name == task.name

      val processEndSubscription = vscode.tasks.onDidEndTaskProcess(
        event =>
          if (isThisTask(event.execution)) {
            if (execution.isDefined) finishTask()
            else endedBeforeExecution = true
          },
        js.undefined,
        js.undefined
      )
      val taskEndSubscription = vscode.tasks.onDidEndTask(
        event =>
          if (isThisTask(event.execution)) {
            if (execution.isDefined) finishTask()
            else endedBeforeExecution = true
          },
        js.undefined,
        js.undefined
      )
      val taskStartSubscription = vscode.tasks.onDidStartTask(
        event =>
          if (event.execution.task.name == task.name)
            startedExecution = Some(event.execution),
        js.undefined,
        js.undefined
      )
      val subscriptions =
        Seq(processEndSubscription, taskEndSubscription, taskStartSubscription)

      def disposeSubscriptions(): Unit =
        subscriptions.foreach(_.dispose())

      vscode.tasks
        .executeTask(task)
        .toFuture
        .map { returnedExecution =>
          val active = startedExecution.getOrElse(returnedExecution)
          execution = Some(active)
          runningTask = Some(RunningTask(active, ended.future, subscriptions))
          if (endedBeforeExecution || !isRunning(active)) finishTask()
          ended.future.foreach(_ => clear(active))
          ()
        }
        .recoverWith { case error =>
          disposeSubscriptions()
          focuser.foreach(_.dispose())
          Future.failed(error)
        }
    }

  private def isRunning(execution: vscode.TaskExecution): Boolean =
    currentExecution(execution.task.name).isDefined

  private def currentExecution(taskName: String): Option[vscode.TaskExecution] =
    vscode.tasks.taskExecutions.iterator.find(_.task.name == taskName)

  private def clear(execution: vscode.TaskExecution): Unit =
    runningTask match {
      case Some(running) if running.execution == execution =>
        runningTask = None
        running.endSubscriptions.foreach(_.dispose())
      case _ => ()
    }
}
