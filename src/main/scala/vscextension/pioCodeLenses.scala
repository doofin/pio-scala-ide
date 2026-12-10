package vscextension

import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod
import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*
import pio.*

/** This register code lenses for platformio.ini files
  */
object pioCodeLenses {

  def register(context: vscode.ExtensionContext): Unit = {
    val selector =
      vscode
        .DocumentFilter()
        .setLanguage("ini")
        .setScheme("file")

    val provider = vscode.CodeLensProvider({ (document, _) =>
      val ifNotPlatformioIni =
        !pathMod.basename(document.uri.fsPath).equalsIgnoreCase("platformio.ini")

      if (ifNotPlatformioIni) {
        js.Array[vscode.CodeLens]()
      } else {
        val projectDir = pathMod.dirname(document.uri.fsPath)

        docsToLenses(
          text = document.getText(),
          lineCount = document.lineCount.toInt,
          projectDir = projectDir
        ).toJSArray
      }
    })

    context.pushDisposables(
      vscode.languages.registerCodeLensProvider(selector, provider),
      vscode.commands.registerCommand(
        pioCommands.uploadFilesystemImage,
        (x => uploadFSCommand(x.asInstanceOf[UploadFSReq]))
      ),
      vscode.commands.registerCommand(
        pioCommands.uploadAndMonitor,
        (x => uploadAndMonitor(x.asInstanceOf[UploadAndMonitorReq]))
      )
    )
  }

  /** Generates code lenses for the given PlatformIO INI document.
    *
    * @param text
    * @param lineCount
    * @param projectDir
    * @return
    */
  private def docsToLenses(
      text: String,
      lineCount: Int,
      projectDir: String
  ): Seq[vscode.CodeLens] = {
    val envSections =
      PioIniParser
        .parseToSection(text)
        .filter(_.name.startsWith("env:"))

    val envRanges =
      envSections
        .map { section =>
          val environment = section.name.stripPrefix("env:")
          val endPosition =
            if (section.endLineEx < lineCount) {
              new vscode.Position(section.endLineEx, 0)
            } else {
              val lastLine = lineCount - 1
              new vscode.Position(lastLine, 0)
            }
          (
            environment,
            new vscode.Range(
              new vscode.Position(section.startLine, 0),
              endPosition
            )
          )
        }
    envRanges
      .flatMap { case (environment, range) =>
        Seq(
          new vscode.CodeLens(
            range,
            vscode
              .Command(
                title = "Build & Write FS",
                command = pioCommands.uploadFilesystemImage
              )
              .setArguments(js.Array(UploadFSReq(projectDir, environment)))
          ),
          new vscode.CodeLens(
            range,
            vscode
              .Command(
                title = "Upload & Monitor",
                command = pioCommands.uploadAndMonitor
              )
              .setArguments(js.Array(UploadAndMonitorReq(projectDir, environment)))
          )
        )
      }
  }

}
