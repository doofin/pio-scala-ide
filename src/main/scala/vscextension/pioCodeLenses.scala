package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*

import typings.node.pathMod
import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*
import pio.*
import PioIniParser.*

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
        uploadCommand,
        argument => uploadFSCommand(argument)
      )
    )
  }

  private def docsToLenses(
      text: String,
      lineCount: Int,
      projectDir: String
  ): Seq[vscode.CodeLens] =
    PioIniParser
      .parseToSection(text)
      .filter(_.name.startsWith("env:"))
      .map { section =>
        val environment = section.name.stripPrefix("env:")
        val endPosition =
          if (section.endLineEx < lineCount) {
            new vscode.Position(section.endLineEx, 0)
          } else {
            val lastLine = lineCount - 1
            new vscode.Position(lastLine, 0)
          }
        val range = new vscode.Range(
          new vscode.Position(section.startLine, 0),
          endPosition
        )
        val request = js.Dynamic
          .literal(projectDir = projectDir, environment = environment)
          .asInstanceOf[UploadFSReq]

        // aka "Upload Filesystem Image"
        new vscode.CodeLens(
          range,
          vscode
            .Command(
              title = "Write Filesystem",
              command = uploadCommand
            )
            .setArguments(js.Array(request))
        )
      }

}
