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
class PaisaDb private constructor(context: Context, plain: Boolean, sample: Boolean = false) {

    /** True when the file is SQLCipher-encrypted (false inside unit tests, or if SQLCipher failed to start). */
    val encrypted: Boolean = !plain && !sample && !isRobolectric()

    /** True for the made-up "Try sample data" database, which never holds real data. */
    val isSample: Boolean = sample

    private val helper: SupportSQLiteOpenHelper = when {
        sample -> openSample(context.applicationContext)
        plain -> openPlainLegacy(context.applicationContext)
        else -> open(context.applicationContext)
    }

    val db: SupportSQLiteDatabase get() = helper.writableDatabase

    init {
        if (!plain && !sample) migrateLegacy(context.applicationContext)
    }

    /** The sample database: a separate plain file, rebuilt each time sample data is turned on. */
    private fun openSample(context: Context): SupportSQLiteOpenHelper =
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(SAMPLE_NAME).callback(Schema).build(),
        ).also { it.writableDatabase }

    fun close() = helper.close()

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
        // Files from 0.1.3 have only sms_raw: add the newer tables.
        override fun onOpen(db: SupportSQLiteDatabase) = Schema.createPlanTables(db)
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

    private object Schema : SupportSQLiteOpenHelper.Callback(6) {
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
            db.execSQL("CREATE TABLE IF NOT EXISTS txn_note (dedupe_key TEXT PRIMARY KEY, category TEXT, override TEXT)")
            // "Always use this category for this payee".
            db.execSQL("CREATE TABLE IF NOT EXISTS category_rule (payee TEXT PRIMARY KEY, category TEXT NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS setting (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            // Categories from the Google Sheet's Categories tab: a minor (name) under its major.
            val hasOld = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='category'").use { it.count > 0 }
            val hasMajor = hasOld && db.query("PRAGMA table_info(category)").use { c ->
                var found = false
                while (c.moveToNext()) if (c.getString(c.getColumnIndexOrThrow("name")) == "major") found = true
                found
            }
            if (hasOld && !hasMajor) db.execSQL("ALTER TABLE category RENAME TO category_v3")
            db.execSQL("CREATE TABLE IF NOT EXISTS category (name TEXT NOT NULL, major TEXT NOT NULL DEFAULT '', paid_from TEXT NOT NULL DEFAULT '', position INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (major, name))")
            if (hasOld && !hasMajor) {
                db.execSQL("INSERT OR IGNORE INTO category (name, major, paid_from, position) SELECT name, '', paid_from, position FROM category_v3")
                db.execSQL("DROP TABLE category_v3")
            }
            // The category last sent to the Sheet for each row, to spot edits made in the Sheet.
            db.execSQL("CREATE TABLE IF NOT EXISTS sync_state (dedupe_key TEXT PRIMARY KEY, category TEXT NOT NULL, sent_hash TEXT)")
            // 0.1.20: a fingerprint of the row as last sent, so unchanged rows are not sent again.
            val hasHash = db.query("PRAGMA table_info(sync_state)").use { c ->
                var found = false
                while (c.moveToNext()) if (c.getString(c.getColumnIndexOrThrow("name")) == "sent_hash") found = true
                found
            }
            if (!hasHash) db.execSQL("ALTER TABLE sync_state ADD COLUMN sent_hash TEXT")
            // Other people's shares of a split spend.
            db.execSQL("CREATE TABLE IF NOT EXISTS split_share (dedupe_key TEXT NOT NULL, person TEXT NOT NULL, paise INTEGER NOT NULL, PRIMARY KEY (dedupe_key, person))")
            // A credit linked as someone paying back their share.
            db.execSQL("CREATE TABLE IF NOT EXISTS settlement (credit_key TEXT PRIMARY KEY, debit_key TEXT NOT NULL, person TEXT NOT NULL)")
            // A credit received for someone else, linked to the debit that passed it on.
            db.execSQL("CREATE TABLE IF NOT EXISTS pass_link (credit_key TEXT NOT NULL, debit_key TEXT NOT NULL, PRIMARY KEY (credit_key, debit_key))")
            // An owed share closed short: the gap counts as the user's own spend.
            db.execSQL("CREATE TABLE IF NOT EXISTS writeoff (debit_key TEXT NOT NULL, person TEXT NOT NULL, paise INTEGER NOT NULL, PRIMARY KEY (debit_key, person))")
        }

        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
            createPlanTables(db)
            // 0.1.9 kept budget lines on the phone; their names and banks become categories.
            val hadLines = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='budget_line'").use { it.count > 0 }
            if (hadLines) {
                db.execSQL("INSERT OR IGNORE INTO category (name, paid_from, position) SELECT category, paid_from, position FROM budget_line")
                db.execSQL("DROP TABLE budget_line")
                db.execSQL("DROP TABLE IF EXISTS yearly_bill")
            }
        }
    }

    companion object {
        const val NAME = "paisa-secure.db"
        const val LEGACY_NAME = "paisa.db"
        const val SAMPLE_NAME = "paisa-sample.db"

        @Volatile private var instance: PaisaDb? = null
        @Volatile private var sampleInstance: PaisaDb? = null

        /** The database the screens show: the sample one while sample data is on, else the real one. */
        fun get(context: Context): PaisaDb = if (SampleMode.isOn(context)) sample(context) else real(context)

        /** The sample database (made-up data only). */
        fun sample(context: Context): PaisaDb =
            sampleInstance ?: synchronized(this) {
                sampleInstance ?: PaisaDb(context.applicationContext, plain = true, sample = true).also { sampleInstance = it }
            }

        /** Closes and deletes the sample database. The real one is never touched. */
        fun dropSample(context: Context) {
            synchronized(this) {
                sampleInstance?.close()
                sampleInstance = null
                context.applicationContext.deleteDatabase(SAMPLE_NAME)
            }
        }

        /** The real database. New SMS always go here, even while sample data is shown. */
        fun real(context: Context): PaisaDb =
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
            synchronized(this) { instance = null; sampleInstance = null }
            SampleMode.resetForTests()
        }

        private fun isRobolectric() = Build.FINGERPRINT == "robolectric"
    }
}
