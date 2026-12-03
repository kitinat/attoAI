# attoAI

บนเครื่องพัฒนา Windows ให้บิลด์จาก `D:/Programming/REA/attoAI-github-push` เท่านั้น โปรเจกต์เก่า `attoai-app` และ `attoai-live-smooth` เก็บไว้เพื่ออ้างอิง

## ตรวจ W1 แบบออฟไลน์

รัน `./gradlew testDebugUnitTest --tests '*W1OfflineFanTest'` เพื่อทดสอบเพิ่มพัดลมหนึ่งระดับ อ่านค่ากลับ และคืนค่าเดิมบนรถจำลอง การทดสอบนี้ไม่เชื่อมต่ออุปกรณ์

## ประวัติ APK

SHA-256 ของ `attoAI-v0.4.5-preconnect-final-debug.apk` คือ `6628c75e9636745614ed16615e0b72ed6f951cbf12eb2607ac90c6550f05b2f2` ใช้ระบุไฟล์เดิมเท่านั้น บิลด์นี้แยกจาก commit ตรวจ W1 และยังไม่มีผลยืนยันจากรถจริง
