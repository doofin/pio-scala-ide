package vscextension

import typings.vscode.mod as vscode

import scala.concurrent.ExecutionContext.Implicits.global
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

  val uploadCommand = "pio-scala.uploadFilesystemImage"
  private val uploadTaskType = "pio-scala-upload-filesystem"

  /** vsc command to upload the filesystem image
    *
    * @param argument
    */
  def uploadFSCommand(argument: Any): Unit = {
    val request = argument.asInstanceOf[UploadFSReq]
    val task = new vscode.Task(
      taskDefinition = vscode.TaskDefinition(uploadTaskType),
      scope = vscode.TaskScope.Workspace,
      name = s"Upload Filesystem Image: ${request.environment}",
      source = "pio-scala",
      execution = pio.runPio(
        Seq("run", "--environment", request.environment, "--target", "uploadfs"),
        request.projectDir
      )
    )

    pioTasks
      .runWithProgress(task)
      .map { result =>
        result.exitCode.toOption.filter(_ != 0).foreach { exitCode =>
          vscode.window.showErrorMessage(
            s"${task.name} failed with exit code $exitCode"
          )
        }
        ()
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(s"${task.name}: $error")
      }
  }

}
