# بناء Sidra FOX 3.0.1

## متطلبات البناء

- JDK 17.
- Gradle 8.14.
- Android SDK Platform 36.
- Android Build Tools 36.0.0.
- اتصال بالإنترنت لتنزيل اعتماديات Gradle لأول مرة.

## البناء من Android Studio

1. فك ضغط الأرشيف وافتح مجلد `Sidra_Fox_Native` نفسه في Android Studio.
2. اختر JDK 17 من إعدادات Gradle JDK.
3. نفّذ Gradle Sync وانتظر اكتمال تنزيل الاعتماديات.
4. اختر `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
5. عند نجاح البناء ستجد APK التجريبي في:
   `app/build/outputs/apk/debug/app-debug.apk`

## البناء من سطر الأوامر

الأرشيف الأصلي لا يتضمن Gradle Wrapper؛ لذلك يلزم تثبيت Gradle 8.14 على الجهاز ثم تشغيل الأمر من مجلد المشروع:

```bash
gradle --no-daemon --stacktrace :app:assembleDebug
```

## البناء عبر GitHub Actions

ارفع المشروع إلى مستودع GitHub ثم افتح تبويب Actions وشغّل سير العمل `Sidra Fox Android Build` يدوياً، أو ادفع تعديلات إلى الفرع الرئيسي. يجهّز سير العمل Java 17 وGradle 8.14 وAndroid SDK 36، ثم ينشئ APK ويرفعه كـ Artifact باسم `Sidra-Fox-3.0.1-debug`.

## ملاحظات

- معرف التطبيق ثابت: `com.sidra.fox`.
- الإصدار: `3.0.1`، ورقم البناء `14`.
- تم الحفاظ على قاعدة بيانات Room مع ترحيل `5 -> 6`؛ لا تحذف بيانات التطبيق عند التحديث.
- لا ترفع APK إلى المستخدمين قبل نجاح `:app:assembleDebug` على CI، ثم اختبر الترقية على نسخة احتياطية من بيانات إصدار 2.2.0.
