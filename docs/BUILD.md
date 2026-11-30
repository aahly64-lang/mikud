# בנייה מקוד מקור

## דרישות
- JDK 17
- Android SDK עם platform 35 ו-build-tools 35
- Android Studio Ladybug ומעלה (או שורת פקודה בלבד)

## פקודות
```bash
./gradlew testDebugUnitTest      # בדיקות יחידה של מנוע החסימה
./gradlew assembleDebug          # APK לדיבאג (com.avi.mikud.debug, מותקן לצד הגרסה הרגילה)
./gradlew assembleRelease        # APK חתום
./gradlew bundleRelease          # AAB ל-Google Play
```
התוצרים: `app/build/outputs/apk/release/app-release.apk`, `app/build/outputs/bundle/release/app-release.aab`.

## חתימה
- כברירת מחדל נעשה שימוש במפתח הפיתוח `keystore/mikud-dev.jks` שנמצא במאגר, כדי שכל בנייה של CI תהיה עם אותה חתימה ועדכונים יותקנו זה על זה.
- **המפתח הזה ציבורי.** להפצה אמיתית (או ל-Play) צרו מפתח פרטי והגדירו משתני סביבה (או Secrets ב-GitHub Actions):
  `MIKUD_KEYSTORE_FILE`, `MIKUD_KEYSTORE_PASSWORD`, `MIKUD_KEY_ALIAS`, `MIKUD_KEY_PASSWORD`.
- מעבר למפתח אחר מחייב הסרה והתקנה מחדש (Android לא מאפשר עדכון עם חתימה שונה). גבו את ההגדרות לפני כן מתוך האפליקציה.

## גרסה
`version.properties` (`versionCode`, `versionName`). ה-CI מתייג Release בשם `v<versionName>-b<run>`.

## CI
- `.github/workflows/build-apk.yml` – בדיקות, APK, AAB, Release.
- `.github/workflows/smoke-test.yml` – התקנה והפעלה באמולטור API 29 ו-34, צילומי מסך, כשל על קריסה.
- `.github/workflows/toolchain.yml` – תמונת SDK ומטמון Gradle לבנייה במצב offline.
