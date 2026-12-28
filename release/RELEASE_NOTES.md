# PulseVPN v1.0.1 (Hotfix: QUIC-OSSH / Gaming Boost + BE/AMS Route)

**تطوير:** عماد الدين النسمة

## إصلاح عاجل
- **إصلاح خطأ `invalid tunnel protocol: QUICv1`** الذي كان يظهر عند تفعيل تسريع الألعاب (PUBG Mobile / Wild Rift / جميع الألعاب):
  - تصحيح جميع أسماء البروتوكولات لتطابق `psiphon-tunnel-core` تماماً: `QUIC-OSSH` و`TLS-OSSH` و`UNFRONTED-MEEK-*-OSSH` و`FRONTED-MEEK-*-OSSH`.
  - إضافة فلتر حماية `VALID_TUNNEL_PROTOCOLS` في `PulseVpnService` لمنع إرسال أي اسم بروتوكول غير صالح مستقبلاً.
  - تحويل تسريع الألعاب إلى `AUTO_TURBO` (يسابق `QUIC-OSSH` و`OSSH` و`TLS-OSSH` و`SHADOWSOCKS-OSSH` مع إبقاء تمرير `UDP` المرتّب `DSCP EF` مفعّلاً) حتى لا يتوقف الاتصال إذا قُيّد UDP.
  - تعيين **`BE` (بوابة `POP AMS`)** كأولوية افتراضية لـ **PUBG Mobile** و**Wild Rift** بناءً على اختبارك الفعلي من سوريا (**124 ms بنج، 19.4 ms جيتر، 10.1 Mbps تحميل**).

## الملفات المرفقة (أقل من حد GitHub — 25 MB)
- `plusevpn.apk` — `arm64-v8a` (**11.08 MB**)
  SHA-256: `99465980e6a932a13a1877a98230ed6ed3927de6812df629289769b0528d8ed9`
- `plusevpn-armv7.apk` — `armeabi-v7a` (**11.41 MB**)
  SHA-256: `e16b6020cc4526cb04b0fb7e3ac6f9689bf21611c547badf4907a7f14dd13994`

*(ملاحظة: لأن النسخة موقّعة بمفتاح مؤقت جديد، احذف النسخة القديمة من الهاتف قبل تثبيت هذا التحديث إن رفض أندرويد التثبيت فوقها.)*
