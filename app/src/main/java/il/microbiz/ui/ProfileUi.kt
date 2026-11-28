package il.microbiz.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import il.microbiz.domain.BtlStatus
import il.microbiz.domain.IncomeTrack
import il.microbiz.domain.Profile
import il.microbiz.domain.VatStatus

@Composable
private fun Question(text: String) = Text(text, fontWeight = FontWeight.SemiBold)

@Composable
private fun YesNo(value: Boolean, onChange: (Boolean) -> Unit) =
    Choice(listOf(true, false), value, { if (it) "כן" else "לא" }, onChange)

/**
 * שלוש ההגדרות של העסק, כל אחת בכרטיס נפרד: מס הכנסה, מע״מ וביטוח לאומי.
 * הן בלתי תלויות זו בזו, וכל שילוב אפשרי.
 */
@Composable
fun ProfileQuestions(
    track: IncomeTrack, onTrack: (IncomeTrack) -> Unit,
    vat: VatStatus, onVat: (VatStatus) -> Unit,
    btl: BtlStatus, onBtl: (BtlStatus) -> Unit,
    hours: String, onHours: (String) -> Unit,
    vatChangeWarning: Boolean = false,
) {
    Section("א. מס הכנסה") {
        Question("האם אושרת כבעל עסק זעיר?")
        YesNo(track == IncomeTrack.MICRO) { onTrack(if (it) IncomeTrack.MICRO else IncomeTrack.REGULAR) }
        Note(
            if (track == IncomeTrack.MICRO) "ניכוי קבוע של 30% מהמחזור במקום הוצאות בפועל, דיווח שנתי מקוצר עד 31.3, ובדרך כלל בלי מקדמות."
            else "מסלול רגיל: הוצאות מוכרות לפי בפועל, דוח שנתי מלא (טופס 1301), ומקדמות לפי דרישת פקיד השומה.",
        )
    }
    Section("ב. מע״מ") {
        Question("האם את/ה עוסק פטור?")
        YesNo(vat == VatStatus.EXEMPT) { onVat(if (it) VatStatus.EXEMPT else VatStatus.LICENSED) }
        Note(
            if (vat == VatStatus.EXEMPT) "עוסק פטור: קבלות בלבד, בלי מע״מ, והצהרה שנתית על המחזור עד 31.1."
            else "עוסק מורשה: חשבוניות מס עם מע״מ, דיווח ותשלום כל חודשיים עד ה-15, ומספר הקצאה לחשבוניות גדולות.",
        )
        if (vatChangeWarning) Banner("שינוי מעמד במע״מ משנה את סוגי המסמכים מכאן והלאה. מסמכים קיימים לא משתנים. כדאי לעשות זאת רק אחרי שהשינוי אושר ברשות המסים.")
    }
    Section("ג. ביטוח לאומי") {
        Question("מה המעמד שלך בביטוח לאומי?")
        Choice(BtlStatus.entries, btl, { it.label }, onBtl)
        Note(
            if (btl == BtlStatus.SELF_EMPLOYED) "עובד עצמאי: מקדמות חודשיות לפי ההכנסה שדווחה, וכיסוי מלא כולל דמי לידה ופגיעה בעבודה."
            else "עצמאי שאינו עונה להגדרה: ההכנסה מהעסק נבחנת כהכנסה שלא מעבודה, בלי דמי לידה ובלי ביטוח פגיעה בעבודה.",
        )
        Note("עובד עצמאי הוא מי שעובד 20 שעות בשבוע, או מרוויח ₪6,885 בחודש, או עובד 12 שעות ומרוויח ₪2,065 (2026). המעמד הסופי נקבע בביטוח לאומי.")
        Field("שעות עבודה בעסק בשבוע (ממוצע)", hours, { onHours(it.filter(Char::isDigit)) }, number = true)
    }
}

/** סיכום של מה שההגדרות אומרות בפועל. */
@Composable
fun ProfileSummary(p: Profile) = Banner(
    buildString {
        append(if (p.isMicro) "מס הכנסה: דיווח מקוצר עד 31.3" else "מס הכנסה: דוח שנתי מלא")
        append(if (p.isLicensed) " · מע״מ: חשבוניות מס, דיווח דו-חודשי" else " · מע״מ: קבלות, הצהרה עד 31.1")
        append(if (p.btl == BtlStatus.SELF_EMPLOYED) " · ביטוח לאומי: מקדמות חודשיות" else " · ביטוח לאומי: הכנסה שלא מעבודה")
        if (p.needsTaxCoordination) append(" · תיאום מס בכל ינואר")
    },
    color = MaterialTheme.colorScheme.secondary,
)
