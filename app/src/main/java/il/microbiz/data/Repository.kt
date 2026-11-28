package il.microbiz.data

import androidx.room.withTransaction
import il.microbiz.domain.Allocation
import il.microbiz.domain.DocType
import il.microbiz.domain.DocumentRules
import il.microbiz.domain.ExpenseLine
import il.microbiz.domain.Money
import il.microbiz.domain.PaymentMethod
import il.microbiz.domain.Payments
import il.microbiz.domain.Vat
import il.microbiz.domain.VatStatus
import il.microbiz.domain.YearParams
import il.microbiz.pdf.DocumentPdf
import il.microbiz.pdf.PdfWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

data class DocumentDraft(
    val type: DocType,
    val date: LocalDate,
    val clientId: Long?,
    val clientName: String,
    val clientTaxId: String,
    val clientIsBusiness: Boolean,
    val description: String,
    val net: Long?,
    val paymentMethod: PaymentMethod?,
    val reference: String,
    val withholding: Long = 0,
    /** קבלה שסוגרת חשבונית מס קיימת. */
    val paysForId: Long? = null,
)

class AppException(message: String) : Exception(message)

class Repository(
    private val db: AppDatabase,
    private val filesDir: File,
    private val cacheDir: File,
    private val dbFile: File,
    private val pdfWriter: PdfWriter = DocumentPdf,
    /** נקרא אחרי כל שינוי בנתונים (לגיבוי האוטומטי). */
    private val onDataChanged: () -> Unit = {},
) {
    val business = db.business().observe()
    val documents = db.documents().observeAll()
    val clients = db.clients().observeAll()
    val expenses = db.expenses().observeAll()
    val filings = db.filings().observeAll()
    val payments = db.payments().observeAll()
    val yearParams = db.yearParams().observeAll()
    val vatHistory = db.vatStatus().observeAll()

    /**
     * מעבר בין עוסק פטור לעוסק מורשה מתאריך מסוים. מסמכים קודמים לא משתנים ונספרים לפי המעמד הקודם.
     * [firstNumber] הוא מספר המסמך הראשון מהסוג החדש (אם כבר הוצאו כאלה בפנקס).
     */
    suspend fun changeVatStatus(newStatus: VatStatus, from: LocalDate, firstNumber: Long? = null, today: LocalDate = LocalDate.now()) = withContext(Dispatchers.IO) {
        val b = db.business().get() ?: throw AppException("לא הוגדרו פרטי העסק")
        if (newStatus == b.vatStatus) throw AppException("זה כבר המעמד הנוכחי")
        if (from.isAfter(today)) throw AppException("תאריך המעבר לא יכול להיות עתידי")
        val lastDoc = db.documents().all().maxOfOrNull { it.date }
        if (lastDoc != null && from.isBefore(lastDoc)) throw AppException("תאריך המעבר מוקדם מהמסמך האחרון (${lastDoc}). מסמכים שהופקו לא משתנים")
        db.withTransaction {
            if (db.vatStatus().all().isEmpty()) db.vatStatus().insert(VatStatusEntity(fromDate = LocalDate.of(2000, 1, 1), status = b.vatStatus))
            db.vatStatus().insert(VatStatusEntity(fromDate = from, status = newStatus))
            db.business().save(b.copy(vatStatus = newStatus))
            val main = b.copy(vatStatus = newStatus).profile.issuableTypes.first()
            if (firstNumber != null && firstNumber > 0 && db.documents().all().none { it.type == main }) {
                db.sequences().save(SequenceEntity(main, firstNumber))
            }
        }
        onDataChanged()
    }

    /** פרמטרים לשנה, כולל עדכונים של המשתמש. */
    suspend fun params(year: Int): YearParams =
        YearParams.forYear(year, db.yearParams().get(year)?.let { mapOf(year to YearParamsJson.fromJson(it.json)) } ?: emptyMap())

    suspend fun saveParams(p: YearParams) {
        YearParamsJson.validate(p)?.let { throw AppException(it) }
        db.yearParams().save(YearParamsEntity(p.year, YearParamsJson.toJson(p)))
        onDataChanged()
    }

    suspend fun resetParams(year: Int) { db.yearParams().delete(year); onDataChanged() }

    fun document(id: Long) = db.documents().observe(id)
    fun creditsFor(id: Long) = db.documents().observeCreditsFor(id)

    suspend fun completeOnboarding(b: BusinessEntity, firstNumber: Long) = db.withTransaction {
        db.business().save(b)
        DocType.entries.forEach { type ->
            if (db.sequences().get(type) == null) {
                // המספר מהאשף חל על סוג המסמך הראשי של העסק. שאר הסוגים מתחילים מ-1.
                val main = b.profile.issuableTypes.first()
                db.sequences().save(SequenceEntity(type, if (type == main) firstNumber else 1))
            }
        }
    }

    suspend fun saveBusiness(b: BusinessEntity) { db.business().save(b); onDataChanged() }

    suspend fun nextNumber(type: DocType): Long = db.sequences().get(type)?.next ?: 1

    /** מפיק מסמך: בודק, נותן מספר רץ בתוך טרנזקציה, שומר, ומפיק PDF עם טביעת SHA-256. */
    suspend fun issue(draft: DocumentDraft, today: LocalDate = LocalDate.now()): DocumentEntity = withContext(Dispatchers.IO) {
        DocumentRules.validateNew(draft.net, draft.date, today, draft.clientName, draft.description)?.let { throw AppException(it.message) }
        val business = db.business().get() ?: throw AppException("לא הוגדרו פרטי העסק")
        val profile = business.profile
        if (draft.type !in profile.issuableTypes) throw AppException("${draft.type.label} לא זמינה ל${profile.vat.label}")
        val params = params(draft.date.year)
        val net = draft.net!!
        val vat = if (draft.type.hasVat) Vat.onNet(net, params.vatRate) else 0L
        val needsAllocation = Allocation.isRequired(profile, draft.type, draft.clientIsBusiness, net, draft.date, params)
        val hasPayment = draft.type != DocType.TAX_INVOICE
        if (draft.paysForId != null) {
            if (draft.type != DocType.RECEIPT) throw AppException("תשלום על חשבונית מס מתועד בקבלה")
            val invoice = db.documents().get(draft.paysForId) ?: throw AppException("החשבונית לא נמצאה")
            if (invoice.type != DocType.TAX_INVOICE) throw AppException("אפשר להפיק קבלה רק על חשבונית מס")
            DocumentRules.validatePayment(remainingFor(invoice), net)?.let { throw AppException(it.message) }
        }

        val saved = db.withTransaction {
            val clientId = draft.clientId ?: ensureClient(draft)
            val number = nextNumber(draft.type)
            val doc = DocumentEntity(
                type = draft.type, number = number, date = draft.date,
                clientId = clientId, clientName = draft.clientName.trim(), clientTaxId = draft.clientTaxId.trim(),
                clientIsBusiness = draft.clientIsBusiness, description = draft.description.trim(),
                net = net, vat = vat, vatRateBp = params.vatRate.movePointRight(4).toInt(),
                paymentMethod = if (hasPayment) draft.paymentMethod else null,
                reference = if (hasPayment) draft.reference.trim() else "",
                withholding = draft.withholding, allocationRequired = needsAllocation,
                paysForId = draft.paysForId,
            )
            val id = db.documents().insert(doc)
            db.sequences().save(SequenceEntity(draft.type, number + 1))
            doc.copy(id = id)
        }
        renderPdf(saved).also { onDataChanged() }
    }

    /** חשבונית זיכוי למסמך קיים. המסמך המקורי לא משתנה. */
    suspend fun issueCredit(originalId: Long, net: Long?, reason: String, today: LocalDate = LocalDate.now()): DocumentEntity = withContext(Dispatchers.IO) {
        val original = db.documents().get(originalId) ?: throw AppException("המסמך לא נמצא")
        if (!original.type.hasVat || original.type == DocType.CREDIT_NOTE) throw AppException("אפשר לזכות רק חשבונית מס")
        val credited = db.documents().creditsFor(originalId).sumOf { it.net }
        DocumentRules.validateCredit(original.net, credited, net, reason)?.let { throw AppException(it.message) }
        val rate = BigDecimal(original.vatRateBp).movePointLeft(4)
        val saved = db.withTransaction {
            val number = nextNumber(DocType.CREDIT_NOTE)
            val doc = DocumentEntity(
                type = DocType.CREDIT_NOTE, number = number, date = today,
                clientId = original.clientId, clientName = original.clientName, clientTaxId = original.clientTaxId,
                clientIsBusiness = original.clientIsBusiness, description = reason.trim(),
                net = net!!, vat = Vat.onNet(net, rate), vatRateBp = original.vatRateBp,
                paymentMethod = null, reference = "", creditForId = original.id,
            )
            val id = db.documents().insert(doc)
            db.sequences().save(SequenceEntity(DocType.CREDIT_NOTE, number + 1))
            doc.copy(id = id)
        }
        renderPdf(saved).also { onDataChanged() }
    }

    /** ביטול קבלה של עוסק פטור. המסמך נשאר ברצף עם סימון וסיבה. */
    suspend fun cancel(id: Long, reason: String) = withContext(Dispatchers.IO) {
        if (reason.isBlank()) throw AppException("חובה לציין סיבה")
        val doc = db.documents().get(id) ?: throw AppException("המסמך לא נמצא")
        if (doc.type.hasVat) throw AppException("חשבונית מס מתקנים בחשבונית זיכוי ולא בביטול")
        if (db.documents().cancel(id, reason.trim()) == 0) throw AppException("המסמך כבר בוטל")
        onDataChanged()
    }

    /** הזנת מספר הקצאה שהתקבל מרשות המסים. ה-PDF מופק מחדש וכולל את המספר. */
    suspend fun setAllocation(id: Long, no: String) = withContext(Dispatchers.IO) {
        val clean = no.filter(Char::isDigit)
        if (clean.length < 6) throw AppException("מספר ההקצאה לא נראה תקין")
        if (db.documents().setAllocation(id, clean) == 0) throw AppException("כבר הוזן מספר הקצאה למסמך")
        db.documents().get(id)?.let { renderPdf(it, suffix = "-alloc") }
        onDataChanged()
    }

    /** יתרה לתשלום בחשבונית מס, אחרי זיכויים וקבלות. */
    suspend fun remainingFor(invoice: DocumentEntity): Long = Payments.remaining(
        invoice.total,
        db.documents().creditsFor(invoice.id).sumOf { it.total },
        db.documents().paymentsFor(invoice.id).sumOf { it.total },
    )

    private suspend fun ensureClient(d: DocumentDraft): Long =
        db.clients().byName(d.clientName.trim())?.id
            ?: db.clients().insert(ClientEntity(name = d.clientName.trim(), taxId = d.clientTaxId.trim(), isBusiness = d.clientIsBusiness))

    private suspend fun renderPdf(doc: DocumentEntity, suffix: String = ""): DocumentEntity {
        val business = db.business().get() ?: return doc
        val original = (doc.creditForId ?: doc.paysForId)?.let { db.documents().get(it) }
        val file = File(filesDir, "docs/${doc.type.name.lowercase()}-${doc.displayNumber}$suffix.pdf")
        pdfWriter.write(file, business, doc, original)
        val hash = DocumentPdf.sha256(file)
        db.documents().setPdf(doc.id, file.absolutePath, hash)
        return doc.copy(pdfPath = file.absolutePath, sha256 = hash)
    }

    suspend fun saveClient(c: ClientEntity) { db.clients().save(c); onDataChanged() }

    /** קובץ ה-PDF של מסמך. נמצא לפי שם הקובץ, כדי שיעבוד גם אחרי שחזור במכשיר אחר. */
    fun pdfFile(d: DocumentEntity): File? = d.pdfPath?.let { File(filesDir, "docs/" + File(it).name) }?.takeIf { it.exists() }
    fun imageFile(e: ExpenseEntity): File? = e.imagePath?.let { File(filesDir, "expenses/" + File(it).name) }?.takeIf { it.exists() }
    val expensesDir get() = File(filesDir, "expenses").apply { mkdirs() }

    fun close() = db.close()

    suspend fun addExpense(date: LocalDate, supplier: String, docNo: String, gross: Long?, vat: Long?, category: ExpenseCategory, today: LocalDate = LocalDate.now(), imagePath: String? = null) {
        if (gross == null || gross <= 0) throw AppException("יש להזין סכום")
        if (supplier.isBlank()) throw AppException("יש להזין ספק")
        if (date.isAfter(today)) throw AppException("תאריך עתידי")
        val v = vat ?: 0
        if (v > gross) throw AppException("המע״מ גבוה מהסכום הכולל")
        db.expenses().insert(ExpenseEntity(date = date, supplier = supplier.trim(), docNo = docNo.trim(), gross = gross, vat = v, category = category, imagePath = imagePath))
        onDataChanged()
    }

    suspend fun deleteExpense(id: Long) {
        db.expenses().get(id)?.let { e -> imageFile(e)?.delete() }
        db.expenses().delete(id)
        onDataChanged()
    }

    suspend fun setFiled(key: String, filed: Boolean, amount: Long? = null) {
        if (filed) db.filings().save(FilingEntity(key, System.currentTimeMillis(), amount)) else db.filings().delete(key)
        onDataChanged()
    }

    suspend fun documentCount(): Int = db.documents().all().size

    suspend fun addPayment(kind: PaymentKind, date: LocalDate, amount: Long?, note: String = "", today: LocalDate = LocalDate.now()) {
        if (amount == null || amount <= 0) throw AppException("יש להזין סכום")
        if (date.isAfter(today)) throw AppException("תאריך עתידי")
        db.payments().insert(PaymentEntity(kind = kind, date = date, amount = amount, note = note.trim()))
        onDataChanged()
    }

    suspend fun deletePayment(id: Long) { db.payments().delete(id); onDataChanged() }

    /** ספר תקבולים כ-CSV (UTF-8 עם BOM כדי שאקסל יקרא עברית). */
    suspend fun exportJournalCsv(): File = withContext(Dispatchers.IO) {
        val out = File(cacheDir, "exports/journal.csv").apply { parentFile?.mkdirs() }
        out.writeText("﻿" + journalCsv(db.documents().all()))
        out
    }

    /** גיבוי מלא: מסד הנתונים, כל קובצי ה-PDF ותמונות ההוצאות, ספר תקבולים, הוצאות וטביעות. */
    suspend fun exportZip(target: File = File(cacheDir, "exports/micro-biz-backup-${LocalDate.now()}.zip")): File = withContext(Dispatchers.IO) {
        db.query("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
        Backup.write(target, dbFile, filesDir, journalCsv(db.documents().all()), expensesCsv(db.expenses().all()), paymentsCsv(db.payments().all()))
        target
    }

    companion object {
        private fun csv(vararg v: Any?) = v.joinToString(",") { x ->
            val s = x?.toString() ?: ""
            if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        }

        fun journalCsv(docs: List<DocumentEntity>): String = buildString {
            appendLine(csv("סוג", "מספר", "תאריך", "לקוח", "ע.מ. לקוח", "תיאור", "לפני מע״מ", "מע״מ", "סה״כ", "אמצעי תשלום", "אסמכתא", "מספר הקצאה", "מזכה את", "סטטוס", "SHA-256"))
            val byId = docs.associateBy { it.id }
            docs.forEach { d ->
                appendLine(csv(
                    d.type.label, d.displayNumber, d.date, d.clientName, d.clientTaxId, d.description,
                    Money.plain(d.net), Money.plain(d.vat), Money.plain(d.total),
                    d.paymentMethod?.label, d.reference, d.allocationNo,
                    d.creditForId?.let { byId[it] }?.let { "${it.type.label} ${it.displayNumber}" },
                    if (d.status == DocStatus.CANCELLED) "בוטל: ${d.cancelReason}" else "הופק", d.sha256,
                ))
            }
        }

        fun expensesCsv(list: List<ExpenseEntity>): String = buildString {
            appendLine(csv("תאריך", "ספק", "מס׳ מסמך", "קטגוריה", "סכום כולל", "מע״מ תשומות"))
            list.sortedBy { it.date }.forEach { appendLine(csv(it.date, it.supplier, it.docNo, it.category.label, Money.plain(it.gross), Money.plain(it.vat))) }
        }

        fun paymentsCsv(list: List<PaymentEntity>): String = buildString {
            appendLine(csv("תאריך", "סוג", "סכום", "הערה"))
            list.sortedBy { it.date }.forEach { appendLine(csv(it.date, it.kind.label, Money.plain(it.amount), it.note)) }
        }

        fun expenseLines(list: List<ExpenseEntity>): List<ExpenseLine> = list.map { it.line() }
    }
}
