package vscextension

import typings.vscode.mod as vscode
import vscextension.pioTasks.runAndFocusError
import vscextension.pioTasks.taskPioBuild

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.util.Failure
import scala.util.Success

import vscextension.pioTasks.*

/** the wrapper for pio commands
  */
object pio {
  val mName = "pio-scala"
  val mProblemMatchers = js.Array("$pio-scala-gcc")

  /** runs the pio command line binary in the path
    *
    * @param cwd
    *   current working directory
    */
  def runPio(args: Seq[String], cwd: String) = {
    new vscode.ProcessExecution(
      "pio",
      args.toJSArray,
      vscode.ProcessExecutionOptions().setCwd(cwd)
    )
  }

  /** runs the monitor and resets the DTR and RTS for muc
    *
    * pio device monitor --dtr 1 --rts 0
    */
  def runMonitor(environment: String, projectDir: String) = runPio(
    Seq("run", "-e", environment, "-t", "monitor"),
    projectDir
  )

  def runUploadAndMonitor(environment: String, projectDir: String) = runPio(
    Seq("run", "-e", environment, "-t", "upload", "-t", "monitor"),
    projectDir
  )

  def runBuild(projectDir: String) = runPio(
    Seq("run"),
    projectDir
  )

  /** install all dependencies for the platform.ini
    */
  def runPkgInst(projectDir: String) = runPio(
    Seq("pkg", "install"),
    projectDir
  )

  /** Runs the PlatformIO command to build or write the filesystem image
    *
    * @param isBuildOrWrite
    *   true to build the filesystem image, false to write it
    * @return
    */
  def runFilesystem(environment: String, projectDir: String, isBuildOrWrite: Boolean) = {
    val target =
      if (isBuildOrWrite)
        "buildfs"
      else "uploadfs"
    runPio(
      Seq("run", "--environment", environment, "--target", target),
      projectDir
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

  /** vsc command to upload the filesystem image
    *
    * @param argument
    */
  def uploadFSCommand(request: UploadFSReq): Unit = {
    val tasks = Seq(
      taskFilesystem(request.projectDir, request.environment, isBuildOrWrite = true),
      taskFilesystem(request.projectDir, request.environment, isBuildOrWrite = false)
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
    val task = taskUploadAndMonitor(request.projectDir, request.environment)

// focus is not working
    val errorFocuser = new PioTaskErrorFocuser(request.projectDir)

    vscUtils.startTask(
      task,
      { () =>
        errorFocuser.startListenErr()
      }
    )

  }

  def uploadAndMonitorDefault(): Unit =
    pioEnv
      .findProjectDirs()
      .flatMap { projectDirs =>
        pioEnv.selectProject(projectDirs).flatMap {
          case Some(projectDir) =>
            pioEnv.readConfig(projectDir).map { document =>
              pioEnv.getDefaultEnvironment(
                PioIniParser.defaultEnvironments(document.getText())
              ) match {
                case Some(environment) =>
                  uploadAndMonitor(UploadAndMonitorReq(projectDir, environment))
                case None =>
                  vscode.window.showErrorMessage(
                    "pioScala: Set exactly one default environment in platformio.ini before uploading."
                  )
                  ()
              }
            }
          case None => Future.successful(())
        }
      }
      .failed
      .foreach { error =>
        vscode.window.showErrorMessage(s"pioScala: Could not start upload & monitor: $error")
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
              val task = taskPioBuild(projectDir)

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
