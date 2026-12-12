package vscextension

import scala.scalajs.js.JSConverters.*

import munit.FunSuite

class StatusBarTest extends FunSuite {
  test("offers upload and monitor only for one default environment") {
    assertEquals(pioEnv.getDefaultEnvironment(Seq.empty), None)
    assertEquals(
      pioEnv.getDefaultEnvironment(Seq("esp32c3-vibevk1")),
      Some("esp32c3-vibevk1")
    )
    assertEquals(
      pioEnv.getDefaultEnvironment(Seq("first", "second")),
      None
    )
  }

  test("puts the platformio.ini action before environment choices") {
    val items = pioEnv.envPickerItems(Seq("first", "second"))

    assertEquals(
      items.iterator.map(_.label).toSeq,
      Seq(pioEnv.openConfigChoiceLabel, "first", "second")
    )
    assertEquals(
      items(0).description.toOption,
      Some("Open this project's PlatformIO configuration")
    )
  }
}
