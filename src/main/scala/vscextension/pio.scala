package vscextension

import typings.vscode.mod as vscode

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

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

  /** Creates a VS Code task for uploading and monitoring the firmware.
    *
    * @param projectDir
    * @param environment
    * @return
    */
  private[vscextension] def pioUploadTask(
      projectDir: String,
      environment: String
  ): vscode.Task =
    /* platformio run --target upload --target monitor */
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition("pio-scala-upload-monitor"),
      scope = vscode.TaskScope.Workspace,
      name = s"Upload: $environment",
      source = "pio-scala",
      execution = runPio(
        Seq("run", "--environment", environment, "--target", "upload", "--target", "monitor"),
        projectDir
      ),
      problemMatchers = js.Array(pioTasks.gccProblemMatcher)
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

    pioTasks
      .runWithProgressAndFocusFirstError(uploadTask, request.projectDir)
      .map { result =>
        result.exitCode.toOption match {
          case Some(0) =>
            vscode.window.showInformationMessage(
              s"Upload & Monitor: ${request.environment} upload succeeded"
            )
            Future.successful(())
          case exitCode =>
            val reason = exitCode.fold("no successful exit code")(code => s"exit code $code")
            vscode.window.showErrorMessage(
              s"Upload & Monitor: ${request.environment} upload failed ($reason)"
            )
            Future.successful(())
        }
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(
          s"Upload & Monitor: ${request.environment}: $error"
        )
      }
  }

}
