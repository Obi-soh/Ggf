# HandCraft – Hand Controlled World

تطبيق Android تجريبي ثلاثي الأبعاد (0.1 Experimental MVP) للتحكم بعالم voxel بحركة اليدين أمام الكاميرا. الحزمة: `com.obi.handcraft`.

## ما تم تنفيذه

- قائمة PLAY / SETTINGS / EXIT حقيقية.
- كاميرا خلفية عبر CameraX مع معاينة صغيرة أثناء اللعب.
- تتبع يدين حقيقي عبر MediaPipe Hand Landmarker، مع 21 نقطة، تمييز اليد اليمنى/اليسرى، وكشف OPEN/FIST.
- عالم voxel محدود مرسوم بـ OpenGL ES 2.0، أرض عشبية وأشجار/مكعبات وسماء وإضاءة عمق.
- يدان افتراضيتان مكعبيتان تتحركان من إحداثيات راحة اليد، وتتحولان بصريًا عند القبض.
- HUD يعرض FPS وحالة الكاميرا وعدد الأيدي والحالات، وإيقاف مؤقت.
- إعدادات أداء منخفضة التفاصيل، ولا يعتمد على ARCore أو الإنترنت وقت التشغيل.

## البناء

1. نزّل نموذج MediaPipe الرسمي إلى `app/src/main/assets/hand_landmarker.task`:
   `https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task`
2. افتح المشروع في Android Studio أو نفّذ:
   `./gradlew assembleDebug`
3. ثبّت: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
4. امنح إذن الكاميرا، ثم PLAY.

يتضمن المستودع GitHub Actions في `.github/workflows/android.yml` لبناء APK Debug تلقائيًا ورفعه كـ artifact.

## الاختبار

تم فصل نقاط التحقق في التطبيق إلى: تشغيل الكاميرا، تحليل صورة CameraX، كشف يد واحدة/يدين، حساب القبضة، إسقاط الإحداثيات إلى العالم، وإطار OpenGL. لا يتوفر في بيئة التطوير الحالية جهاز Redmi 14C أو محاكي Android فعلي، لذلك يلزم تنفيذ اختبار الجهاز الفعلي بعد البناء. عند فقدان اليد لا يتم تحديث موضعها، فلا تتحرك عشوائيًا.

## التراخيص

- MediaPipe Tasks Vision وAndroidX: تراخيص Apache 2.0 الخاصة بها.
- كود HandCraft: MIT (أضف ملف LICENSE عند تحديد صاحب حقوق النشر النهائي).
- نموذج `hand_landmarker.task`: يخضع لشروط النموذج/MediaPipe المنشورة من Google؛ لا تعِد توزيعه خارج شروطه.
