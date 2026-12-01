# FPS Overlay

عداد FPS حقيقي للألعاب (Free Fire وغيرها) فوق الشاشة، خفيف جدًا وبدون مكتبات خارجية.

- بيقرأ فريمات اللعبة من SurfaceFlinger (`dumpsys SurfaceFlinger --latency`)
- قابل للسحب + تحكم في الحجم + تثبيت (اللمس يعدّي للعبة)
- شل واحد دايم وقراءة كل ثانية، وبيوقف لما الشاشة تتطفي
- بيتبني تلقائيًا بـ GitHub Actions: Actions ← آخر Run ← Artifacts ← APK

## التشغيل
1. ثبّت الـ APK وفعّل إذن "العرض فوق التطبيقات".
2. مرة واحدة من الكمبيوتر:
   `adb shell pm grant com.fpsoverlay android.permission.DUMP`
   (أو فعّل خيار Root لو موبايلك معمول له root)
3. اختار اللعبة (Free Fire / MAX أو اكتب الـ package) وشغّل العداد.

## ملاحظة
الأداء بيعتمد على الروم والأندرويد، ولو الصلاحية مش كفاية على جهازك استخدم Root.
