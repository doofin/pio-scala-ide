package vscextension

object PioIniParser {

  /** Represents a section in platformio.ini file.
    *
    * @param name
    *   the name of the section
    * @param startLine
    *   the line number where the section starts
    * @param endLineExclusive
    *   the line number where the section ends (exclusive)
    */
  final case class PioIniSection(
      name: String,
      startLine: Int,
      endLineEx: Int
  )
  private val SectionHeader = """^\[([^\[\]]+)\]$""".r

  def parseToSection(text: String): Seq[PioIniSection] = {
    val lines = text.split("\n", -1).toIndexedSeq
    val headers = lines.zipWithIndex.flatMap { case (line, lineNumber) =>
      line.trim match {
        case SectionHeader(rawName) =>
          val name = rawName.trim
          Some(name -> lineNumber)
        case _ =>
          None
      }
    }

    headers.zipWithIndex.map { case ((name, startLine), index) =>
      val endLineExclusive =
        headers.lift(index + 1).map(_._2).getOrElse(lines.length)
      PioIniSection(name, startLine, endLineExclusive)
    }.filter { section =>
      section.name == "platformio" ||
      (section.name.startsWith("env:") && section.name.stripPrefix("env:").nonEmpty)
    }
  }

}
