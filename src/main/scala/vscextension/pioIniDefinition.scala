package vscextension

import scala.scalajs.js

import typings.node.pathMod
import typings.vscode.mod as vscode

import com.ecofunctor.vsc.facade.vscodeUtils.*

object pioIniDefinition {
  def register(context: vscode.ExtensionContext): Unit = {
    val selector = vscode.DocumentFilter().setLanguage("ini").setScheme("file")
    val provider = vscode.DefinitionProvider((document, position, _) => {
      val isPlatformioIni =
        pathMod.basename(document.uri.fsPath).equalsIgnoreCase("platformio.ini")

      if (!isPlatformioIni) js.Array[vscode.Location]()
      else
        PioIniParser
          .environmentDefinitionAt(
            document.getText(),
            position.line.toInt,
            position.character.toInt
          )
          .map { section =>
            val line = document.lineAt(section.startLine)
            val start = line.text.indexOf(section.name)
            new vscode.Location(
              document.uri,
              new vscode.Range(
                section.startLine,
                start,
                section.startLine,
                start + section.name.length
              )
            )
          }
          .fold(js.Array[vscode.Location]())(location => js.Array(location))
    })

    context.pushDisposable(
      vscode.languages.registerDefinitionProvider(selector, provider)
    )
  }
}
