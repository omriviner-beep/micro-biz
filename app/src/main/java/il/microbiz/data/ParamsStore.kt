package il.microbiz.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import il.microbiz.domain.AllocationThreshold
import il.microbiz.domain.TaxBracket
import il.microbiz.domain.YearParams
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate

/** פרמטרים שנתיים שהמשתמש עדכן בעצמו. נשמרים במסד הנתונים ולכן נכללים בגיבוי. */
@Entity(tableName = "year_params")
data class YearParamsEntity(@PrimaryKey val year: Int, val json: String)

@Dao
interface YearParamsDao {
    @Query("SELECT * FROM year_params") fun observeAll(): Flow<List<YearParamsEntity>>
    @Query("SELECT * FROM year_params WHERE year = :year") suspend fun get(year: Int): YearParamsEntity?
    @Upsert suspend fun save(e: YearParamsEntity)
    @Query("DELETE FROM year_params WHERE year = :year") suspend fun delete(year: Int)
}

object YearParamsJson {
    fun toJson(p: YearParams): String = JSONObject().apply {
        put("year", p.year)
        put("turnoverCap", p.turnoverCap)
        put("flatExpenseRate", p.flatExpenseRate.toPlainString())
        put("vatRate", p.vatRate.toPlainString())
        put("allocationThresholds", JSONArray(p.allocationThresholds.map { JSONObject().put("from", it.from.toString()).put("amount", it.amount) }))
        put("btlMinMonthlyAdvance", p.btlMinMonthlyAdvance)
        put("btlMaxMonthlyAdvance", p.btlMaxMonthlyAdvance)
        put("avgMonthlyWage", p.avgMonthlyWage)
        put("btlFullIncome", p.btlFullIncome)
        put("btlPartialIncome", p.btlPartialIncome)
        put("btlFullHours", p.btlFullHours)
        put("btlPartialHours", p.btlPartialHours)
        put("btlNonWorkExemptFloor", p.btlNonWorkExemptFloor)
        put("btlNonWorkReducedBandTop", p.btlNonWorkReducedBandTop)
        put("btlNonWorkReducedRate", p.btlNonWorkReducedRate.toPlainString())
        put("btlNonWorkFullRate", p.btlNonWorkFullRate.toPlainString())
        put("taxBrackets", JSONArray(p.taxBrackets.map { b -> JSONObject().put("upTo", b.upToMonthly ?: JSONObject.NULL).put("rate", b.rate.toPlainString()) }))
        put("taxBracketsVerified", p.taxBracketsVerified)
    }.toString()

    fun fromJson(s: String): YearParams {
        val o = JSONObject(s)
        fun dec(k: String) = BigDecimal(o.getString(k))
        return YearParams(
            year = o.getInt("year"),
            turnoverCap = o.getLong("turnoverCap"),
            flatExpenseRate = dec("flatExpenseRate"),
            vatRate = dec("vatRate"),
            allocationThresholds = o.getJSONArray("allocationThresholds").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { AllocationThreshold(LocalDate.parse(it.getString("from")), it.getLong("amount")) } }
            },
            btlMinMonthlyAdvance = o.getLong("btlMinMonthlyAdvance"),
            btlMaxMonthlyAdvance = o.getLong("btlMaxMonthlyAdvance"),
            avgMonthlyWage = o.getLong("avgMonthlyWage"),
            btlFullIncome = o.getLong("btlFullIncome"),
            btlPartialIncome = o.getLong("btlPartialIncome"),
            btlFullHours = o.getInt("btlFullHours"),
            btlPartialHours = o.getInt("btlPartialHours"),
            btlNonWorkExemptFloor = o.getLong("btlNonWorkExemptFloor"),
            btlNonWorkReducedBandTop = o.getLong("btlNonWorkReducedBandTop"),
            btlNonWorkReducedRate = dec("btlNonWorkReducedRate"),
            btlNonWorkFullRate = dec("btlNonWorkFullRate"),
            taxBrackets = o.getJSONArray("taxBrackets").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { TaxBracket(if (it.isNull("upTo")) null else it.getLong("upTo"), BigDecimal(it.getString("rate"))) } }
            },
            taxBracketsVerified = o.getBoolean("taxBracketsVerified"),
        )
    }

    /** בדיקת סבירות לפני שמירה. מחזיר הודעת שגיאה או null. */
    fun validate(p: YearParams): String? = when {
        p.turnoverCap <= 0 -> "תקרת המחזור חייבת להיות חיובית"
        p.vatRate < BigDecimal.ZERO || p.vatRate > BigDecimal("0.30") -> "שיעור מע״מ לא סביר"
        p.flatExpenseRate < BigDecimal.ZERO || p.flatExpenseRate > BigDecimal.ONE -> "שיעור ניכוי לא סביר"
        p.btlMaxMonthlyAdvance < p.btlMinMonthlyAdvance -> "המקדמה המקסימלית קטנה מהמינימלית"
        p.taxBrackets.isEmpty() || p.taxBrackets.last().upToMonthly != null -> "המדרגה האחרונה צריכה להיות ללא תקרה"
        p.taxBrackets.dropLast(1).map { it.upToMonthly!! }.zipWithNext().any { (a, b) -> b <= a } -> "תקרות המדרגות צריכות לעלות"
        p.taxBrackets.any { it.rate < BigDecimal.ZERO || it.rate > BigDecimal.ONE } -> "שיעור מס לא סביר"
        else -> null
    }
}
