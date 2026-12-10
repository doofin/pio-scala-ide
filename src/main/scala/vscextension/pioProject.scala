package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

object pioProject {
  private val projectConfigGlob = "**/platformio.ini"
  private val ignoredPathsGlob = "**/{.git,node_modules,.pio}/**"

  /** get the first PlatformIO project directory found in the workspace
    */
  def getProjectDir() = getAllProjectDirs().map(_.headOption)

  /** get all PlatformIO project directories found in the workspace
    *
    * @return
    *   A Future containing a sequence of all project directories.
    */
  def getAllProjectDirs() = {
    val dirs =
      vscode.workspace
        .findFiles(projectConfigGlob, ignoredPathsGlob, 100)
        .toFuture
        .map { configFiles =>
          configFiles.iterator
            .map(configFile => pathMod.dirname(configFile.fsPath))
            .toSeq
            .distinct
            .sorted
        }
    dirs
  }

  /** use to select a PlatformIO project from the given list of project directories. not used yet
    *
    * @param projectDirs
    * @param title
    * @param placeHolder
    * @return
    */
  def selectProject(
      projectDirs: Seq[String],
      title: String,
      placeHolder: String
  ): Future[Option[String]] =
    projectDirs match {
      case Seq()           => Future.successful(None)
      case Seq(projectDir) => Future.successful(Some(projectDir))
      case dirs            =>
        vscode.window
          .showQuickPick(
            js.Array(dirs*),
            vscode
              .QuickPickOptions()
              .setTitle(title)
              .setPlaceHolder(placeHolder)
          )
          .toFuture
          .map(_.toOption)
    }
}
