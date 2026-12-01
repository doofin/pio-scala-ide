package vscextension

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.JSConverters.*
import scala.scalajs.js.Thenable.Implicits.*

import typings.node.{nodeColonfsMod, osMod, pathMod}
import typings.vscode.mod as vscode
import munit.FunSuite

class codeLensTest extends FunSuite {
  test("provides an upload filesystem lens for each environment section") {
    val extension =
      vscode.extensions.getExtension[js.Any]("test.vscode-scalajs-hello")
    assert(extension.isDefined, "Scala.js extension was not found")

    val tempDirectory =
      nodeColonfsMod
        .mkdtempSync(pathMod.join(osMod.tmpdir(), "pio-scala-"))
        .toString
    val configPath = pathMod.join(tempDirectory, "platformio.ini")
    nodeColonfsMod.writeFileSync(
      configPath,
      """[platformio]
default_envs = blackpill_f401ce

[env:blackpill_f401ce]
platform = ststm32

[other]
value = ignored

[env:second]
platform = ststm32
"""
    )
    val uri = vscode.Uri.file(configPath)

    extension.get
      .activate()
      .toFuture
      .flatMap(_ => vscode.workspace.openTextDocument(uri).toFuture)
      .flatMap(document => vscode.languages.setTextDocumentLanguage(document, "ini").toFuture)
      .flatMap(_ =>
        vscode.commands
          .executeCommand[js.Array[js.Dynamic]](
            "vscode.executeCodeLensProvider",
            uri
          )
          .toFuture
      )
      .map { lenses =>
        assertEquals(lenses.length, 2)
        val commands = lenses.iterator.map(_.selectDynamic("command")).toSeq
        assertEquals(
          commands.map(_.selectDynamic("title").asInstanceOf[String]),
          Seq("Upload Filesystem Image", "Upload Filesystem Image")
        )
        val requests = commands.map { command =>
          command
            .selectDynamic("arguments")
            .asInstanceOf[js.Array[js.Dynamic]](0)
        }
        assertEquals(
          requests.map(_.selectDynamic("environment").asInstanceOf[String]),
          Seq("blackpill_f401ce", "second")
        )
        assertEquals(
          requests.map(_.selectDynamic("projectDir").asInstanceOf[String]),
          Seq(tempDirectory, tempDirectory)
        )
      }
      .andThen { case _ =>
        nodeColonfsMod.unlinkSync(configPath)
        nodeColonfsMod.rmdirSync(tempDirectory)
      }
  }
}
