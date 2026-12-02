package vscextension

import scala.scalajs.js
import typings.vscode.mod as vscode
import vscextension.facade.vscodeUtils.consoleLog

import IntegrationTestMain.extension

import Mocha.*

/** The main entry for integration test, via Mocha framework. Munit tests are also supported but
  * require additional setup
  */
object pioBuildTest {
  def test1(): Unit = {
    suite("pio commands integration suite") { () =>
      test("pio build command exists") { () =>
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
