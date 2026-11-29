package app.paisa.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.paisa.CrashLog
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * The app's one database, encrypted with SQLCipher. The passphrase is random per install and kept
 * wrapped by a key in the Android Keystore ([DbKey]), so the file is unreadable off the phone.
 *
 * Versions up to 0.1.3 kept SMS in a plain `paisa.db`; on first open those rows are copied across and
 * the old file is deleted.
 */
class PaisaDb private constructor(context: Context, plain: Boolean) {

    /** True when the file is SQLCipher-encrypted (false inside unit tests, or if SQLCipher failed to start). */
    val encrypted: Boolean = !plain && !isRobolectric()

    private val helper: SupportSQLiteOpenHelper =
        if (plain) openPlainLegacy(context.applicationContext) else open(context.applicationContext)

    val db: SupportSQLiteDatabase get() = helper.writableDatabase

    init {
        if (!plain) migrateLegacy(context.applicationContext)
    }

    /**
     * Fallback when SQLCipher can't start on this phone: keep using the old plain file, so the app
     * still works and nothing is lost. Settings then says the data isn't encrypted.
     */
    private fun openPlainLegacy(context: Context): SupportSQLiteOpenHelper =
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(LEGACY_NAME).callback(LegacySchema).build(),
        ).also { it.writableDatabase }

    private object LegacySchema : SupportSQLiteOpenHelper.Callback(1) {
        override fun onCreate(db: SupportSQLiteDatabase) = Schema.onCreate(db)
        // Files from 0.1.3 have only sms_raw: add the Phase 2 tables.
        override fun onOpen(db: SupportSQLiteDatabase) {
            val has = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='budget_line'").use { it.count > 0 }
            if (!has) Schema.createPlanTables(db)
        }
        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private fun open(context: Context): SupportSQLiteOpenHelper {
        val factory: SupportSQLiteOpenHelper.Factory = if (isRobolectric()) {
            FrameworkSQLiteOpenHelperFactory()
        } else {
            System.loadLibrary("sqlcipher")
            SupportOpenHelperFactory(passphraseOrReset(context))
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(NAME)
            .callback(Schema)
            .build()
        return factory.create(config).also { it.writableDatabase }
    }

    /**
     * The passphrase, or a new one when the Keystore can no longer unwrap the old one (it is lost
     * when the phone's screen lock is removed). The old file can then never be read, so it is
     * replaced by a fresh database; the inbox scan brings back SMS still on the phone.
     */
    private fun passphraseOrReset(context: Context): ByteArray = try {
        DbKey.passphrase(context)
    } catch (t: java.security.GeneralSecurityException) {
        CrashLog.record(context, t)
        context.deleteDatabase(NAME)
        DbKey.reset(context)
        DbKey.passphrase(context)
    }

    private fun migrateLegacy(context: Context) {
        val old = context.getDatabasePath(LEGACY_NAME)
        if (!old.exists()) return
        runCatching {
            SQLiteDatabase.openDatabase(old.path, null, SQLiteDatabase.OPEN_READONLY).use { src ->
                src.rawQuery("SELECT raw_id, sms_id, sender, body, received_at, parsed FROM sms_raw", null).use { c ->
                    val dst = db
                    dst.beginTransaction()
                    try {
                        while (c.moveToNext()) {
                            val v = ContentValues().apply {
                                put("raw_id", c.getString(0))
                                if (!c.isNull(1)) put("sms_id", c.getLong(1))
                                put("sender", c.getString(2))
                                put("body", c.getString(3))
                                put("received_at", c.getLong(4))
                                put("parsed", c.getString(5))
                            }
                            dst.insert("sms_raw", SQLiteDatabase.CONFLICT_IGNORE, v)
                        }
                        dst.setTransactionSuccessful()
                    } finally {
                        dst.endTransaction()
                    }
                }
            }
        }.onSuccess {
            context.deleteDatabase(LEGACY_NAME)
        }.onFailure { CrashLog.record(context, it) }
    }

    private object Schema : SupportSQLiteOpenHelper.Callback(1) {
        override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE sms_raw (
                    raw_id TEXT PRIMARY KEY,
                    sms_id INTEGER,
                    sender TEXT NOT NULL,
                    body TEXT NOT NULL,
                    received_at INTEGER NOT NULL,
                    parsed TEXT NOT NULL DEFAULT 'needs_review',
                    UNIQUE(sender, body, received_at)
                )
                """.trimIndent(),
            )
            createPlanTables(db)
        }

        fun createPlanTables(db: SupportSQLiteDatabase) {
            // What the user set on one ledger row, keyed by its dedupe key.
            db.execSQL("CREATE TABLE txn_note (dedupe_key TEXT PRIMARY KEY, category TEXT, override TEXT)")
            // "Always use this category for this payee".
            db.execSQL("CREATE TABLE category_rule (payee TEXT PRIMARY KEY, category TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE budget_line (category TEXT PRIMARY KEY, monthly_paise INTEGER NOT NULL, " +
                    "paid_from TEXT NOT NULL DEFAULT '', kind TEXT NOT NULL DEFAULT 'Expense', position INTEGER NOT NULL DEFAULT 0)",
            )
            db.execSQL(
                "CREATE TABLE yearly_bill (id TEXT PRIMARY KEY, name TEXT NOT NULL, annual_paise INTEGER NOT NULL, " +
                    "due_month INTEGER, last_paid_on TEXT, last_paid_paise INTEGER)",
            )
            db.execSQL("CREATE TABLE setting (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        }

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object {
        const val NAME = "paisa-secure.db"
        const val LEGACY_NAME = "paisa.db"

        @Volatile private var instance: PaisaDb? = null

        fun get(context: Context): PaisaDb =
            instance ?: synchronized(this) {
                instance ?: try {
                    PaisaDb(context.applicationContext, plain = false)
                } catch (t: Throwable) {
                    CrashLog.record(context, t)
                    PaisaDb(context.applicationContext, plain = true)
                }.also { instance = it }
            }

        /** Unit tests only: forget the open database between tests. */
        internal fun resetForTests() {
            synchronized(this) { instance = null }
        }

        private fun isRobolectric() = Build.FINGERPRINT == "robolectric"
    }
}
