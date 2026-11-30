# ארכיטקטורה

## שכבות
```
ui/            Compose screens + ViewModels (MVVM), ניווט, ערכת נושא
domain/
  model/       מודלים טהורים (Profile, Schedule, QuickBlock, StrictState, AppSettings...)
  engine/      מנוע ההחלטות – Kotlin טהור, ללא תלות ב-Android, נבדק ביחידות
  security/    PinHasher (PBKDF2), BackupCrypto (AES-GCM)
data/
  db/          Room: פרופילים, אירועי חסימה, שימוש יומי, סשנים, יעדים, מצב רוח, יומן ביקורת
  prefs/       DataStore + KeystoreCipher (מפתח AES ב-Android Keystore)
  system/      AppsRepository, UsageRepository (UsageStatsManager), PermissionChecker, DeviceState
  repo/        ProfileRepository, RuleStore (תמונת מצב מאוחדת), ControlRepository (כל הפעולות + אכיפת נעילות), BackupRepository
enforcement/   BlockAccessibilityService, BlockActivity, NotificationBlockerService, BrowserSupport, AdultDomains
work/          Scheduler (AlarmManager), Notifier, MaintenanceWorker (WorkManager), Receivers (Boot/Time/Package/Tick), ClockGuard
widget/        StatusWidget, QuickBlockTileService
di/            Hilt
```

## הפרדה בין החלטה לאכיפה
`BlockingEngine` מקבל `EngineState` (פרופילים, חסימה מהירה, מצב קפדני, פומודורו, הגדרות, שעה, מקור נתוני שימוש) ומחזיר `Decision`:
`ALLOW / BLOCK / WARN / REQUIRE_APPROVAL / REQUIRE_COOLDOWN / ENFORCEMENT_UNAVAILABLE`, יחד עם הסיבה (`BlockReason`), הפרופיל/ים התואמים, עד מתי והפעולה הבאה.
השכבה האוכפת (`BlockAccessibilityService`) רק מתרגמת החלטה לפעולה: מעבר למסך הבית + `BlockActivity`, הודעה, או כלום.

## כללי המנוע
- פרופיל בלי לוח זמנים ובלי מגבלות = פעיל תמיד.
- תנאים (לוח זמנים, מגבלת זמן, מגבלת פתיחות) משולבים ב-AND או OR לפי בחירת המשתמש.
- כמה פרופילים חלים ← ההחלטה המחמירה ביותר מנצחת; ההחלטה הראשית היא זו שנמשכת הכי הרבה זמן, וכל הסיבות מוצגות.
- לוח זמנים שחוצה חצות שייך ליום שבו הוא מתחיל. `activeUntil` משרשר חלונות צמודים.
- "יום" מתחיל בשעה שנבחרה בהגדרות (`dayStartMinute`), השבוע מתחיל בראשון או בשני.
- אפליקציות חיוניות ומוגנות (חייגן, הגדרות, מקלדת, מסך הבית, ממשק המערכת, מיקוד עצמה) לעולם אינן נחסמות.
- WARN כשנשארו פחות מ-2 דקות למגבלה.

## נעילות ומצב קפדני
`ControlRepository.guard()` בודק כל פעולה משנה (עריכה, מחיקה, השבתה, השהיה, עצירת חסימה מהירה, שינוי הגדרות) מול מצב קפדני ונעילות פרופיל. שינוי שמחמיר בלבד מותר תמיד. שחרור דורש את אחת שיטות השחרור שנבחרו (טיימר, PIN, מטען, השהיית צינון, סיום פרופילים).
`ClockGuard` שומר עוגן זמן-קיר מול `elapsedRealtime` ומפצה על הזזת שעון קדימה כדי לא לקצר נעילות.

## נתוני שימוש
`UsageRepository` מעבד `UsageEvents` במודל "חזית יחידה" (RESUMED/PAUSED/STOPPED, כיבוי/הדלקת מסך, KEYGUARD_HIDDEN לספירת פתיחות נעילה), סינון פתיחות חוזרות תוך 10 שניות, מטמון של 15 שניות. `MaintenanceWorker` שומר תמונת מצב יומית ב-Room כל 30 דקות כדי שהסטטיסטיקה לא תלויה במגבלת ההיסטוריה של המערכת.

## אמינות ברקע
- AlarmManager מדויק לגבול הבא (התחלה/סוף לוח זמנים, סוף חסימה מהירה, 5 דקות לפני התחלה).
- WorkManager תקופתי (30 דק') כגיבוי, בדיקת "השירות כבוי", דוחות.
- Receivers ל-BOOT_COMPLETED, TIME_SET, TIMEZONE_CHANGED, החלפת אפליקציה.
- השירות בודק מחדש כל 20 שניות כשהמסך דולק (גבולות זמן תוך כדי שימוש).

## אבטחה
- PIN: PBKDF2-HMAC-SHA256, 120,000 איטרציות, salt אקראי, השהיה מדורגת אחרי ניסיונות כושלים; ה-hash מוצפן גם ב-Keystore.
- גיבוי: קובץ `MKD1` – AES-256-GCM עם מפתח מ-PBKDF2 (200,000) מסיסמה שהמשתמש בוחר.
- `allowBackup` כבוי לנתונים רגישים, אין הרשאת אינטרנט.
