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

  val uploadCommand = pioCommands.uploadFilesystemImage
  private val uploadTaskType = "pio-scala-upload-filesystem"

  def taskPioFilesystem(
      projectDir: String,
      environment: String,
      target: String
  ): vscode.Task = {
    val taskName =
      if (target == "buildfs") s"Build Filesystem: $environment"
      else s"Write Filesystem: $environment"
    new vscode.Task(
      taskDefinition = vscode.TaskDefinition(uploadTaskType),
      scope = vscode.TaskScope.Workspace,
      name = taskName,
      source = "pio-scala",
      execution = runPio(
        Seq("run", "--environment", environment, "--target", target),
        projectDir
      )
    )
  }

  /** vsc command to upload the filesystem image
    *
    * @param argument
    */
  def uploadFSCommand(argument: Any): Unit = {
    val request = argument.asInstanceOf[UploadFSReq]
    val tasks = Seq(
      taskPioFilesystem(request.projectDir, request.environment, "buildfs"),
      taskPioFilesystem(request.projectDir, request.environment, "uploadfs")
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

}
