package vscextension

import scala.scalajs.js.JSConverters.*

import munit.FunSuite

class StatusBarTest extends FunSuite {
  test("puts the platformio.ini action before environment choices") {
    val items = pioEnvironment.environmentPickerItems(Seq("first", "second"))

    assertEquals(
      items.iterator.map(_.label).toSeq,
      Seq(pioEnvironment.openConfigChoiceLabel, "first", "second")
    )
    assertEquals(
      items(0).description.toOption,
      Some("Open this project's PlatformIO configuration")
    )
  }
}
