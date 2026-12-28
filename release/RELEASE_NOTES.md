# PulseVPN v1.0 (Smart Auto • Syria & Gaming Edition)

**تطوير:** عماد الدين النسمة

## الملفات المرفقة (أقل من حد GitHub — 25 MB)
- `plusevpn.apk` — لجميع هواتف أندرويد الحديثة (`arm64-v8a`)، مضغوط عبر R8 وShrinkResources (**11.08 MB**).
- `plusevpn-armv7.apk` — للهواتف الأقدم 32-بت (`armeabi-v7a`) (**11.41 MB**).
- `SHA256SUMS.txt` — بصمات التحقق من سلامة الملفين:
  - `plusevpn.apk`: `493dead5a261a36a1d8d7f5fd33e632b683c46c1b2bfcc84e6f889d2a38b4a4c`
  - `plusevpn-armv7.apk`: `c7681cb4126f981f48d9f0f4039763c56a4994484aff7b72aeb30ea54c61fae0`

*(تم تقليص الحجم من 60 MB إلى 11 MB عبر فصل معمارية المعالج + R8 + ShrinkResources؛ ملف النسخة الشاملة لكل المعماريات موجود في `app/build/outputs/apk/release/app-release.apk` بحجم 39 MB.)*

## إعدادات Smart Auto (ضغطة واحدة Connect — مضبوطة لسوريا والألعاب)
- **تجاوز الحجب تلقائياً (`AUTO_TURBO`):** يسابق `QUICv1` و`QUIC` و`OSSH` و`TLS` و`SSH` و`MEEK` مع `UseIndistinguishableTLS`.
- **أسرع منطقة تلقائياً:** يختار من 275 عقدة نظيفة مع أولوية طبيعية لمراكز أوروبا الأقرب لسوريا (`DE` / `NL` / `GB` / `FR`).
- **MTU 1320 آمن لسوريا:** يمنع تقطيع الحزم على خطوط Syria Telecom وSyriatel/MTN 4G.
- **2x Multipath Pool + 12x Workers** ومهلة انتقال سريعة **60 ثانية**.
- **DNS Cache + TCP-over-SOCKS5** (`1.1.1.1` / `8.8.8.8` / `9.9.9.9`).

## دعم PUBG Mobile وWild Rift
- بطاقات أولوية في تبويب **Games** وأزرار تسريع سريعة من الشاشة الرئيسية.
- تمرير UDP مباشر بترتيب **FIFO** مع `DSCP EF (0xB8)` ومهلة NAT **120 ثانية** لمنع انقطاع اللوبي والمباريات.
- دعم تقسيم النفق حسب التطبيق (`Games Only` / `Bypass Selected`).

## ملاحظة التوقيع
الملفان موقّعان (v1 + v2 + v3) بمفتاح مؤقت للتثبيت المباشر فوراً؛ للتحديثات المستقبلية أو النشر على Google Play استخدم مفتاح توقيع دائم خاص بك.
