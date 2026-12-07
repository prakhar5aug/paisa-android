package app.paisa

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Saves the last crash's stack trace in app-private storage so the app can show it on the next launch
 * and the user can share it. It holds code locations only, never SMS text or amounts.
 */
object CrashLog {

    private fun file(context: Context) = File(context.noBackupFilesDir, "last-crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(app).writeText(describe(error)) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(context: Context, error: Throwable) {
        runCatching { file(context).writeText(describe(error)) }
    }

    fun read(context: Context): String? = file(context).takeIf { it.exists() }?.readText()

    fun clear(context: Context) {
        file(context).delete()
    }

    private fun describe(error: Throwable): String {
        val out = StringWriter()
        error.printStackTrace(PrintWriter(out))
        return "Amanat ${BuildConfig.VERSION_NAME} on Android ${android.os.Build.VERSION.RELEASE} " +
            "(${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL})\n\n" +
            out.toString().lineSequence().take(60).joinToString("\n")
    }
}
