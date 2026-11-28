"""
בניית המדריך למשתמש כ-PDF שאפשר לחפש בו.

    python3 docs/guide/build.py

למה WeasyPrint ולא דפדפן: Chromium כותב טקסט עברי ל-PDF בסדר חזותי, ואז חיפוש
צירוף מילים ("גיבוי אוטומטי") נכשל ברוב הצופים. WeasyPrint, יחד עם גופן אחד שמכיל
עברית, לטינית ופיסוק (fonts/heebo-*.woff2), כותב כל משפט כרצף אחד בסדר לוגי.
הסקריפט גם בודק בסוף שצירופים נפוצים נמצאים בחיפוש.
"""
import pathlib, shutil, sys
import weasyprint

here = pathlib.Path(__file__).resolve().parent
out = here / "micro-biz-user-guide.pdf"
weasyprint.HTML(here / "user-guide.html").write_pdf(out)
shutil.copy(out, here.parent.parent / "app/src/main/assets/user-guide.pdf")

# בדיקת חיפוש עם PDFium (המנוע של Chrome, Google Drive והצופה של אנדרואיד)
try:
    import pypdfium2 as pdfium
except ImportError:
    print(f"{out} נבנה. (להתקנת בדיקת החיפוש: pip install pypdfium2)")
    sys.exit(0)
doc = pdfium.PdfDocument(str(out))
phrases = ["גיבוי אוטומטי", "מספר הקצאה", "חשבונית זיכוי", "עוסק פטור", "דיווח מקוצר", "ביטוח לאומי",
           "Drive", "Micro-Biz", "תיאום מס", "שחזור מגיבוי"]
# הערה: צירוף של כמה מילים באנגלית בתוך שורה עברית ("Google Drive") נמצא ב-pdf.js אבל לא ב-PDFium,
# שהופך את סדר המילים הלטיניות בשורה מימין לשמאל. מילה בודדת נמצאת בשניהם.
failed = []
for ph in phrases:
    hits = 0
    for i in range(len(doc)):
        s = doc[i].get_textpage().search(ph)
        while s.get_next():
            hits += 1
    print(f"  {ph}: {hits}")
    if hits == 0:
        failed.append(ph)
print(f"{out.name}: {len(doc)} עמודים, {out.stat().st_size // 1024}KB")
if failed:
    sys.exit(f"לא נמצאו בחיפוש: {failed}")
