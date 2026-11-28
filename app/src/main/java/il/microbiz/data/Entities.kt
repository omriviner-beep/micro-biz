package il.microbiz.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.DocLine
import il.microbiz.domain.DocType
import il.microbiz.domain.ExpenseLine
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.Profile
import il.microbiz.domain.VatStatus
import java.time.LocalDate

/** פרטי העסק. שורה אחת בלבד (id = 1). */
@Entity(tableName = "business")
data class BusinessEntity(
    @PrimaryKey val id: Int = 1,
    val name: String,
    val taxId: String,
    val address: String,
    val phone: String,
    val email: String,
    val vatStatus: VatStatus,
    val incomeTrack: IncomeTrack,
    val btlStatus: BtlStatus,
    val hasSalary: Boolean,
    /** משכורת ברוטו חודשית באגורות (לחישוב הפרשה למס). */
    val monthlySalary: Long = 0,
    val weeklyHours: Int = 0,
    /** מחזור שהיה לפני תחילת השימוש באפליקציה, בשנת [openingYear]. */
    val openingTurnover: Long = 0,
    val openingYear: Int,
    /** השנה האחרונה שבה סומן שבוצע תיאום מס. */
    val taxCoordinationYear: Int? = null,
    /** ההכנסה החודשית שדווחה לביטוח לאומי (בסיס המקדמות). */
    @ColumnInfo(defaultValue = "0") val btlDeclaredMonthlyIncome: Long = 0,
    /** המקדמה החודשית לביטוח לאומי, כפי שמופיעה בהודעה מביטוח לאומי. */
    @ColumnInfo(defaultValue = "0") val btlMonthlyAdvance: Long = 0,
) {
    val profile get() = Profile(vatStatus, incomeTrack, btlStatus, hasSalary)
}

/** המספר הבא לכל סוג מסמך. המספור רציף ונפרד לכל סוג. */
@Entity(tableName = "sequence")
data class SequenceEntity(@PrimaryKey val type: DocType, val next: Long)

@Entity(tableName = "client", indices = [Index("name")])
data class ClientEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val taxId: String = "",
    val phone: String = "",
    val email: String = "",
    /** לקוח שהוא עוסק (לצורך מספר הקצאה). */
    val isBusiness: Boolean = false,
    /** קרוב משפחה (לכלל 25% של עסק זעיר). */
    val isRelative: Boolean = false,
)

enum class DocStatus { ISSUED, CANCELLED }

/**
 * מסמך שהופק ללקוח. אחרי ההפקה אי אפשר לשנות סכומים או למחוק (נאכף גם בטריגרים במסד הנתונים).
 * פרטי הלקוח נשמרים כעותק, כדי שעריכת כרטיס הלקוח לא תשנה מסמך קיים.
 */
@Entity(
    tableName = "document",
    indices = [Index(value = ["type", "number"], unique = true), Index("date"), Index("clientId")],
)
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: DocType,
    val number: Long,
    val date: LocalDate,
    val clientId: Long?,
    val clientName: String,
    val clientTaxId: String,
    val clientIsBusiness: Boolean,
    val description: String,
    val net: Long,
    val vat: Long,
    /** שיעור המע״מ בנקודות בסיס (1800 = 18%). */
    val vatRateBp: Int,
    val paymentMethod: PaymentMethod?,
    val reference: String,
    val withholding: Long = 0,
    /** בחשבונית זיכוי: המסמך שהיא מזכה. */
    val creditForId: Long? = null,
    /** בקבלה: חשבונית המס שהתשלום הזה סוגר (כולה או חלקה). */
    val paysForId: Long? = null,
    val allocationRequired: Boolean = false,
    val allocationNo: String? = null,
    val status: DocStatus = DocStatus.ISSUED,
    val cancelReason: String? = null,
    val pdfPath: String? = null,
    val sha256: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val total get() = net + vat
    val displayNumber get() = number.toString().padStart(4, '0')
    val allocationPending get() = allocationRequired && allocationNo.isNullOrBlank()
    fun line() = DocLine(type, date, net, vat, cancelled = status == DocStatus.CANCELLED)
}

enum class ExpenseCategory(val label: String) {
    MATERIALS("חומרי גלם"),
    EQUIPMENT("ציוד"),
    VEHICLE("רכב"),
    MARKETING("שיווק"),
    OFFICE("משרד ותקשורת"),
    OTHER("אחר"),
}

@Entity(tableName = "expense", indices = [Index("date")])
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: LocalDate,
    val supplier: String,
    val docNo: String,
    val gross: Long,
    /** מע״מ תשומות שבחשבונית הספק. */
    val vat: Long,
    val category: ExpenseCategory,
    val imagePath: String? = null,
) {
    fun line() = ExpenseLine(date, gross, vat, isEquipment = category == ExpenseCategory.EQUIPMENT)
}

enum class PaymentKind(val label: String) {
    BTL("ביטוח לאומי"),
    TAX_ADVANCE("מקדמת מס הכנסה"),
}

/** תשלום לרשות: מקדמה לביטוח לאומי או מקדמת מס הכנסה. */
@Entity(tableName = "payment", indices = [Index("date")])
data class PaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: PaymentKind,
    val date: LocalDate,
    val amount: Long,
    val note: String = "",
)

/** שינוי מעמד במע״מ החל מתאריך. השורה הראשונה היא המעמד המקורי. */
@Entity(tableName = "vat_status")
data class VatStatusEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fromDate: LocalDate,
    val status: VatStatus,
)

/** סימון "הוגש" לדיווח (מע״מ לתקופה, דיווח מקוצר לשנה וכו׳). */
@Entity(tableName = "filing")
data class FilingEntity(
    @PrimaryKey val key: String,
    val filedAt: Long,
    val amount: Long? = null,
)
