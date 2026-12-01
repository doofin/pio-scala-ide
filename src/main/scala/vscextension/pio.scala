package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.vscode.mod as vscode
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

  /** vsc command to upload the filesystem image
    *
    * @param argument
    */
  def uploadFSCommand(argument: Any): Unit = {
    val request = argument.asInstanceOf[UploadFSReq]
    val task = new vscode.Task(
      js.Dynamic.literal("type" -> uploadCommand).asInstanceOf[vscode.TaskDefinition],
      vscode.TaskScope.Workspace,
      s"Upload Filesystem Image: ${request.environment}",
      "pio-scala",
      pio.runPio(
        Seq("run", "--environment", request.environment, "--target", "uploadfs"),
        request.projectDir
      )
    )

    vscode.tasks.executeTask(task).toFuture.failed.foreach { error =>
      vscode.window.showErrorMessage(
        s"pio-scala: Failed to start filesystem upload: $error"
      )
    }
  }

}
