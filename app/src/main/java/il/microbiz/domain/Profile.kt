package il.microbiz.domain

/** מעמד מול מע״מ. */
enum class VatStatus(val label: String) {
    EXEMPT("עוסק פטור"),
    LICENSED("עוסק מורשה"),
}

/** מסלול מול מס הכנסה. */
enum class IncomeTrack(val label: String) {
    MICRO("בעל עסק זעיר (30%)"),
    REGULAR("מסלול רגיל"),
}

/** מעמד מול ביטוח לאומי. */
enum class BtlStatus(val label: String) {
    SELF_EMPLOYED("עובד עצמאי"),
    NOT_MEETING_DEFINITION("עצמאי שאינו עונה להגדרה"),
}

enum class DocType(val label: String, val hasVat: Boolean) {
    RECEIPT("קבלה", false),
    TAX_INVOICE("חשבונית מס", true),
    TAX_INVOICE_RECEIPT("חשבונית מס קבלה", true),
    CREDIT_NOTE("חשבונית זיכוי", true),
}

enum class PaymentMethod(val label: String) {
    BIT("ביט"),
    CASH("מזומן"),
    TRANSFER("העברה"),
    CREDIT("אשראי"),
    CHECK("צ׳ק"),
    PAYBOX("פייבוקס"),
}

/**
 * ארבע ההגדרות של העסק. הן בלתי תלויות זו בזו, ומהן נגזרים סוגי המסמכים, הדיווחים והחישובים.
 */
data class Profile(
    val vat: VatStatus,
    val track: IncomeTrack,
    val btl: BtlStatus,
    val hasSalary: Boolean,
) {
    val isLicensed get() = vat == VatStatus.LICENSED
    val isMicro get() = track == IncomeTrack.MICRO

    /** אילו מסמכים אפשר להפיק ישירות מהמסך "מסמך חדש". */
    val issuableTypes: List<DocType>
        get() = if (isLicensed) listOf(DocType.TAX_INVOICE_RECEIPT, DocType.TAX_INVOICE, DocType.RECEIPT)
        else listOf(DocType.RECEIPT)

    /** עוסק מורשה מתקן בחשבונית זיכוי. עוסק פטור מבטל קבלה עם סיבה. */
    val correctsWithCreditNote get() = isLicensed

    /** האם מסמך מסוג זה נכנס למחזור העסקאות. */
    fun countsAsTurnover(type: DocType): Boolean = when (type) {
        DocType.TAX_INVOICE, DocType.TAX_INVOICE_RECEIPT, DocType.CREDIT_NOTE -> isLicensed
        // לעוסק מורשה קבלה רק מתעדת תשלום על חשבונית קיימת. לעוסק פטור היא המסמך היחיד.
        DocType.RECEIPT -> !isLicensed
    }

    /** מסלול זעיר עם משכורת מחייב תיאום מס, אחרת צריך דוח שנתי מלא. */
    val needsTaxCoordination get() = isMicro && hasSalary

    companion object {
        val DEFAULT = Profile(VatStatus.LICENSED, IncomeTrack.MICRO, BtlStatus.SELF_EMPLOYED, hasSalary = true)
    }
}
