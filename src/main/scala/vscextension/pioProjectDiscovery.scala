package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

object pioProjectDiscovery {
  private val projectConfigGlob = "**/platformio.ini"
  private val ignoredPathsGlob = "**/{.git,node_modules,.pio}/**"

  def findProjectDirs(): Future[Seq[String]] =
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
