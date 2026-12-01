package vscextension

import typings.vscode.mod as vscode
import vscextension.facade.vscodeUtils.consoleLog

import scala.scalajs.js

import Mocha.*

/** The main entry for integration test, via Mocha framework. Munit tests are also supported but
  * require additional setup
  */
object pioBuildTest {
  def test1(): Unit = {
    suite("pio commands integration suite") { () =>
      test("pio build command exists") { () =>
        val extension =
          vscode.extensions.getExtension[js.Any]("test.vscode-scalajs-hello")

        extension.get
          .activate()
          .`then`((_: js.Any) =>
            vscode.commands
              .getCommands()
              .`then`((commands: js.Array[String]) => {
                assert(
                  commands.contains("pio-scala.buildProject"),
                  "pio-scala.buildProject is not registered"
                )
              })
          )
          .asInstanceOf[js.Thenable[Unit]]
      }
    }

  }

}
