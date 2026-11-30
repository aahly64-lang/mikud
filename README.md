# מיקוד (Mikud)

אפליקציית Android מקורית לניהול זמן מסך, חסימת אפליקציות ואתרים ושליטה עצמית. מקומית לחלוטין: בלי שרת, בלי חשבון, בלי פרסומות ובלי מנוי.

## הורדה והתקנה

- **APK אחרון:** https://github.com/aahly64-lang/mikud/releases/latest/download/mikud.apk
- כל דחיפה ל-`main` בונה APK ו-AAB חתומים ומפרסמת Release חדש.
- דורש Android 10 ומעלה.

שלבי התקנה בטלפון:
1. פתחו את הקישור בטלפון והורידו את `mikud.apk`.
2. אשרו "התקנה ממקורות לא ידועים" לדפדפן/מנהל הקבצים.
3. פתחו את האפליקציה ועברו על אשף ההרשאות.
4. **Android 13 ומעלה:** כדי להפעיל את שירות הנגישות לאפליקציה שהותקנה מחוץ לחנות, יש להיכנס ל: הגדרות → אפליקציות → מיקוד → תפריט ⋮ → "התרת הגדרות מוגבלות", ורק אחר כך להפעיל את השירות בהגדרות הנגישות.
5. בטלפונים של Xiaomi / Samsung / Huawei / OnePlus וכו' יש לבטל אופטימיזציית סוללה ולאפשר הפעלה אוטומטית (ראו [פתרון תקלות](docs/TROUBLESHOOTING.md)).

## תיעוד

| מסמך | תוכן |
|---|---|
| [docs/USER_GUIDE.md](docs/USER_GUIDE.md) | מדריך משתמש |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | ארכיטקטורה ומבנה הקוד |
| [docs/BUILD.md](docs/BUILD.md) | בנייה מקוד מקור, חתימה, AAB |
| [docs/FEATURES.md](docs/FEATURES.md) | מה הושלם ומה נשאר |
| [docs/LIMITATIONS.md](docs/LIMITATIONS.md) | מגבלות טכניות של Android ושל האפליקציה |
| [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) | פתרון תקלות לפי יצרן |
| [docs/PRIVACY.md](docs/PRIVACY.md) | מדיניות פרטיות |
| [docs/TEST_REPORT.md](docs/TEST_REPORT.md) | דוח בדיקות |

## טכנולוגיות

Kotlin, Jetpack Compose, Material 3, Hilt, Room, DataStore, Coroutines/Flow, WorkManager, AlarmManager, AccessibilityService, UsageStatsManager, Android Keystore. Clean Architecture + MVVM.
