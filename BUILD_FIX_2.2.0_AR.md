# إصلاح بناء Sidra Fox 2.2.0

## سبب الفشل الذي عالجه هذا الإصدار

كان سجل GitHub Actions يوضح أن `android-actions/setup-android@v3` استدعى
` sdkmanager tools ` أثناء إعداد البيئة، ثم فشل برسالة:

`Warning: Failed to find package 'tools'`

حزمة Android SDK المسماة `tools` قديمة وغير متاحة في مستودع SDK الحالي.
لم يكن الفشل في كود Kotlin أو Jetpack Compose؛ فقد توقف الـ workflow قبل
بدء مهمة `:app:assembleDebug`.

## التعديل

- تحديد `packages: platform-tools` صراحةً في خطوة `setup-android` حتى لا
  تستخدم الخطوة قائمة الحزم القديمة الافتراضية.
- تثبيت `platforms;android-36` و`build-tools;36.0.0` و`platform-tools`
  صراحةً بواسطة `sdkmanager`.
- إضافة خطوة تحقق من Java وGradle وحزم Android SDK.
- إضافة تحقق من وجود APK غير فارغ قبل رفع Artifact.
- إضافة صلاحيات GitHub الدنيا المطلوبة للقراءة.

## ما لم يتغير

- اسم التطبيق: Sidra Fox.
- applicationId وnamespace: `com.sidra.fox`.
- الأيقونة الأصلية `app/src/main/res/drawable/app_icon.png`.
- ملفات قاعدة المعرفة والمحادثات وملفات Kotlin وبقية موارد المشروع.
- إصدار التطبيق `2.2.0` ورقم البناء `12`.

## حدود التحقق

هذا التعديل يعالج خطأ حزمة SDK المحدد في سجل البناء. لا يعني ذلك أن تجميع
Android قد نجح بالفعل؛ يجب تشغيل GitHub Actions بعد رفع المشروع والتحقق من
نجاح `:app:assembleDebug` وظهور Artifact. كما أن تحديث ARCD ما زال يعلن
تخطي التحديث إذا لم يجد أزواجاً عربية صالحة؛ لم تُستبدل بياناته ببيانات
مصطنعة.
