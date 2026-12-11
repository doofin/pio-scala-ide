package vscextension

import typings.vscode.mod as vscode
import vscextension.pioTasks.runAndFocusError
import vscextension.pioTasks.taskPioRun

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.util.Failure
import scala.util.Success

/** the wrapper for pio commands
  */
object pio {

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
    new vscode.ProcessExecution(
      "pio",
      args.toJSArray,
      vscode.ProcessExecutionOptions().setCwd(cwd)
    )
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
      ),
      problemMatchers = js.Array("$pio-scala-gcc")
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
      execution = runPio(
        Seq("run", "-e", environment, "-t", "upload", "-t", "monitor"),
        projectDir
      ),
      problemMatchers = js.Array("$pio-scala-gcc")
    )

  /** vsc command to upload the filesystem image
    *
    * @param argument
    */
  def uploadFSCommand(request: UploadFSReq): Unit = {
    val tasks = Seq(
      pioFilesystemTask(request.projectDir, request.environment, isBuildOrWrite = true),
      pioFilesystemTask(request.projectDir, request.environment, isBuildOrWrite = false)
    )

    vscUtils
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
  def uploadAndMonitor(request: UploadAndMonitorReq): Unit = {
    val task = pioUploadAndMonitorTask(request.projectDir, request.environment)

// focus is not working
    val errorFocuser = new PioTaskErrorFocuser(request.projectDir)

    vscUtils.startTask(
      task,
      { () =>
        errorFocuser.startListenErr()
      }
    )

  }

  def buildProject(): Unit = {
    val projDir =
      pioProject
        .getProjectDir()

    projDir
      .onComplete {
        case Success(projectDirs) =>
          projectDirs match {
            case Some(projectDir) =>
              val task = taskPioRun(projectDir)

              runAndFocusError(task, projectDir).onComplete {
                case Failure(error) =>
                  vscode.window.showErrorMessage(s"${task.name}: $error")
                case _ =>
                  vscode.window.showInformationMessage(s"${task.name} completed.")
              }

            case None =>
              vscode.window.showErrorMessage(
                "pio-scala: No pio project found with platformio.ini."
              )
          }
        case Failure(error) =>
          vscode.window.showErrorMessage(
            s"pio-scala: Could not search for PlatformIO projects: $error"
          )
      }
  }

}
