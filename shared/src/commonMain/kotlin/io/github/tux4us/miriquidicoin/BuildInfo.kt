package io.github.tux4us.miriquidicoin

/** Version, beim Start von der Plattform gesetzt. Einzige Stelle zum Ändern: gradle.properties. */
object BuildInfo {
    var VERSION_NAME: String = "?"
        private set
    var VERSION_CODE: Long = 0
        private set

    fun set(name: String, code: Long) { VERSION_NAME = name; VERSION_CODE = code }
}
