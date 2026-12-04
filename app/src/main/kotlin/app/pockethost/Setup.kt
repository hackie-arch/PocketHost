package app.pockethost

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Long-running install jobs. They run in the app scope, so switching tabs doesn't cancel them. */
object Setup {
    /** Title of the job in progress, or null when idle. */
    val busy = MutableStateFlow<String?>(null)
    val output = MutableStateFlow("")

    private fun say(s: String) {
        output.update { (it + s + "\n").takeLast(6000) }
    }

    fun installServer(sw: Software, mc: String) = task("Installing ${sw.label} $mc") {
        Catalog.install(sw, mc) { say(it) }
        val need = Cfg.javaMajor
        if (JavaRuntime.javaHome(need) == null) {
            say("Java $need is not installed yet. Installing it now (a few minutes)…")
            Cfg.javaMajor = JavaRuntime.install(need) { say(it) }
        }
        say("All set. Open Home and tap Start.")
    }

    fun installJava(major: Int) = task("Installing Java $major") {
        Cfg.javaMajor = JavaRuntime.install(major) { say(it) }
        say("Done.")
    }

    fun testJava() = task("Testing Java") {
        say(JavaRuntime.test(Cfg.javaMajor))
    }

    fun removeJava() = task("Removing Java") {
        JavaRuntime.remove()
        say("Java runtime removed.")
    }

    private fun task(title: String, block: suspend () -> Unit) {
        if (busy.value != null) return
        busy.value = title
        output.value = ""
        Host.scope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (e: Exception) {
                say("Error: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                busy.value = null
            }
        }
    }
}
