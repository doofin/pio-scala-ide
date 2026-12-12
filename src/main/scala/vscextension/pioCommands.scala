package vscextension

// Defines command identifier strings for the PlatformIO Scala extension
object pioCommands {
  val prefix = "pio-scala."
  val buildProject = prefix + "buildProject"
  val selectDefaultEnvironment = prefix + "selectDefaultEnvironment"
  val importClangdCompilationDatabase = prefix + "importClangdCompilationDatabase"
  val uploadFilesystemImage = prefix + "uploadFilesystemImage"
  val uploadAndMonitor = prefix + "uploadAndMonitor"
  val uploadAndMonitorDefault = prefix + "uploadAndMonitorDefault"
  val monitorComm = prefix + "monitor"

}
