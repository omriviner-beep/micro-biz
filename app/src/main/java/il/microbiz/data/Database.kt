package il.microbiz.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocType
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.VatStatus
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

class Converters {
    @TypeConverter fun dateToLong(d: LocalDate?): Long? = d?.toEpochDay()
    @TypeConverter fun longToDate(v: Long?): LocalDate? = v?.let(LocalDate::ofEpochDay)
    @TypeConverter fun docType(v: DocType): String = v.name
    @TypeConverter fun docType(v: String): DocType = DocType.valueOf(v)
    @TypeConverter fun vat(v: VatStatus): String = v.name
    @TypeConverter fun vat(v: String): VatStatus = VatStatus.valueOf(v)
    @TypeConverter fun track(v: IncomeTrack): String = v.name
    @TypeConverter fun track(v: String): IncomeTrack = IncomeTrack.valueOf(v)
    @TypeConverter fun btl(v: BtlStatus): String = v.name
    @TypeConverter fun btl(v: String): BtlStatus = BtlStatus.valueOf(v)
    @TypeConverter fun pay(v: PaymentMethod?): String? = v?.name
    @TypeConverter fun pay(v: String?): PaymentMethod? = v?.let(PaymentMethod::valueOf)
    @TypeConverter fun status(v: DocStatus): String = v.name
    @TypeConverter fun status(v: String): DocStatus = DocStatus.valueOf(v)
    @TypeConverter fun cat(v: ExpenseCategory): String = v.name
    @TypeConverter fun cat(v: String): ExpenseCategory = ExpenseCategory.valueOf(v)
    @TypeConverter fun kind(v: PaymentKind): String = v.name
    @TypeConverter fun kind(v: String): PaymentKind = PaymentKind.valueOf(v)
}

@Dao
interface BusinessDao {
    @Query("SELECT * FROM business WHERE id = 1") fun observe(): Flow<BusinessEntity?>
    @Query("SELECT * FROM business WHERE id = 1") suspend fun get(): BusinessEntity?
    @Upsert suspend fun save(b: BusinessEntity)
}

@Dao
interface SequenceDao {
    @Query("SELECT * FROM sequence WHERE type = :type") suspend fun get(type: DocType): SequenceEntity?
    @Upsert suspend fun save(s: SequenceEntity)
    @Query("SELECT * FROM sequence") suspend fun all(): List<SequenceEntity>
}

@Dao
interface ClientDao {
    @Query("SELECT * FROM client ORDER BY name") fun observeAll(): Flow<List<ClientEntity>>
    @Query("SELECT * FROM client WHERE id = :id") suspend fun get(id: Long): ClientEntity?
    @Query("SELECT * FROM client WHERE name = :name LIMIT 1") suspend fun byName(name: String): ClientEntity?
    @Insert suspend fun insert(c: ClientEntity): Long
    @Upsert suspend fun save(c: ClientEntity)
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM document ORDER BY date DESC, id DESC") fun observeAll(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM document WHERE id = :id") fun observe(id: Long): Flow<DocumentEntity?>
    @Query("SELECT * FROM document WHERE id = :id") suspend fun get(id: Long): DocumentEntity?
    @Query("SELECT * FROM document ORDER BY type, number") suspend fun all(): List<DocumentEntity>
    @Query("SELECT * FROM document WHERE creditForId = :id") suspend fun creditsFor(id: Long): List<DocumentEntity>
    @Query("SELECT * FROM document WHERE creditForId = :id") fun observeCreditsFor(id: Long): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM document WHERE paysForId = :id AND status = 'ISSUED'") suspend fun paymentsFor(id: Long): List<DocumentEntity>
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(d: DocumentEntity): Long

    // אלה העדכונים היחידים שמותרים אחרי הפקה. הטריגרים במסד חוסמים כל שינוי בסכומים.
    @Query("UPDATE document SET pdfPath = :path, sha256 = :hash WHERE id = :id")
    suspend fun setPdf(id: Long, path: String, hash: String)
    @Query("UPDATE document SET allocationNo = :no WHERE id = :id AND allocationNo IS NULL")
    suspend fun setAllocation(id: Long, no: String): Int
    @Query("UPDATE document SET status = 'CANCELLED', cancelReason = :reason WHERE id = :id AND status = 'ISSUED'")
    suspend fun cancel(id: Long, reason: String): Int
}

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM expense ORDER BY date DESC, id DESC") fun observeAll(): Flow<List<ExpenseEntity>>
    @Query("SELECT * FROM expense") suspend fun all(): List<ExpenseEntity>
    @Query("SELECT * FROM expense WHERE id = :id") suspend fun get(id: Long): ExpenseEntity?
    @Insert suspend fun insert(e: ExpenseEntity): Long
    @Query("DELETE FROM expense WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payment ORDER BY date DESC, id DESC") fun observeAll(): Flow<List<PaymentEntity>>
    @Query("SELECT * FROM payment") suspend fun all(): List<PaymentEntity>
    @Insert suspend fun insert(p: PaymentEntity): Long
    @Query("DELETE FROM payment WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface VatStatusDao {
    @Query("SELECT * FROM vat_status ORDER BY fromDate") fun observeAll(): Flow<List<VatStatusEntity>>
    @Query("SELECT * FROM vat_status ORDER BY fromDate") suspend fun all(): List<VatStatusEntity>
    @Insert suspend fun insert(e: VatStatusEntity): Long
}

@Dao
interface FilingDao {
    @Query("SELECT * FROM filing") fun observeAll(): Flow<List<FilingEntity>>
    @Upsert suspend fun save(f: FilingEntity)
    @Query("DELETE FROM filing WHERE `key` = :key") suspend fun delete(key: String)
}

@Database(
    entities = [BusinessEntity::class, SequenceEntity::class, ClientEntity::class, DocumentEntity::class, ExpenseEntity::class, FilingEntity::class, PaymentEntity::class, YearParamsEntity::class, VatStatusEntity::class],
    version = 5,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun business(): BusinessDao
    abstract fun sequences(): SequenceDao
    abstract fun clients(): ClientDao
    abstract fun documents(): DocumentDao
    abstract fun expenses(): ExpenseDao
    abstract fun filings(): FilingDao
    abstract fun payments(): PaymentDao
    abstract fun yearParams(): YearParamsDao
    abstract fun vatStatus(): VatStatusDao

    companion object {
        const val NAME = "microbiz.db"

        /**
         * כללי ניהול ספרים ברמת מסד הנתונים: אין מחיקה של מסמך, ואין שינוי בשדות שהודפסו עליו.
         * כך גם באג בקוד לא יכול לשנות מסמך שכבר נמסר ללקוח.
         */
        val IMMUTABILITY_TRIGGERS = listOf(
            """CREATE TRIGGER IF NOT EXISTS document_no_delete BEFORE DELETE ON document
               BEGIN SELECT RAISE(ABORT, 'documents cannot be deleted'); END""",
            // נבנה מחדש בכל פתיחה, כדי שעמודות שנוספו בגרסאות חדשות יוגנו גם הן.
            "DROP TRIGGER IF EXISTS document_immutable",
            """CREATE TRIGGER document_immutable BEFORE UPDATE OF
               type, number, date, clientName, clientTaxId, description, net, vat, vatRateBp, paymentMethod, reference, withholding, creditForId, paysForId
               ON document BEGIN SELECT RAISE(ABORT, 'issued documents are immutable'); END""",
        )

        /** גרסה 2: קבלה יכולה לסגור חשבונית מס (paysForId). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE document ADD COLUMN paysForId INTEGER")
            }
        }
        /** גרסה 3: מעקב תשלומים לביטוח לאומי ולמס הכנסה. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE business ADD COLUMN btlDeclaredMonthlyIncome INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE business ADD COLUMN btlMonthlyAdvance INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `payment` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `kind` TEXT NOT NULL, `date` INTEGER NOT NULL, `amount` INTEGER NOT NULL, `note` TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_payment_date` ON `payment` (`date`)")
            }
        }
        /** גרסה 4: פרמטרים שנתיים שהמשתמש עדכן (תקרה, מע״מ, מדרגות וכו׳). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `year_params` (`year` INTEGER NOT NULL, `json` TEXT NOT NULL, PRIMARY KEY(`year`))")
            }
        }
        /** גרסה 5: היסטוריית מעמד במע״מ (מעבר מפטור למורשה באמצע שנה). */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `vat_status` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `fromDate` INTEGER NOT NULL, `status` TEXT NOT NULL)")
            }
        }
        val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

        private val triggers = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) = IMMUTABILITY_TRIGGERS.forEach(db::execSQL)
            override fun onOpen(db: SupportSQLiteDatabase) = IMMUTABILITY_TRIGGERS.forEach(db::execSQL)
        }

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME).addMigrations(*MIGRATIONS).addCallback(triggers).build()

        /** פתיחה של קובץ מסד נתונים בנתיב מסוים (לבדיקות ולשחזור). */
        fun atPath(context: Context, path: String): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, path).addMigrations(*MIGRATIONS).addCallback(triggers).build()

        /** לבדיקות: מסד בזיכרון עם אותם טריגרים. */
        fun inMemory(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).addCallback(triggers).allowMainThreadQueries().build()
    }
}
