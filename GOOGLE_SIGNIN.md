# تسجيل Google الأصلي (نافذة اختيار الحساب)

الزر «Continue with Google» يفتح الآن نافذة النظام الصغيرة لاختيار حساب Google. إذا لم يتوفر ذلك
(لا توجد خدمات Google Play، لا يوجد حساب على الجوال، أو الإعداد ناقص) يرجع التطبيق تلقائياً لطريقة الرمز القديمة.
الحسابات الموجودة لا تتأثر: نفس حساب Firebase ونفس `signInGoogle`.

## الإعداد (مرة واحدة)

1. **بصمة SHA-1 لمفتاح التوقيع**
   `keytool -list -v -keystore wakebox-release.jks -alias wakebox`
   انسخ سطر `SHA1`. (نسخ debug لها بصمة أخرى، فالزر الأصلي يشتغل فقط على النسخ الموقّعة بمفتاح الـ release،
   وعلى غيرها يستعمل التطبيق طريقة الرمز.)

2. **OAuth client نوع Android** في Google Cloud Console (نفس مشروع Firebase) ← APIs & Services ← Credentials
   ← Create credentials ← OAuth client ID ← Application type: **Android**
   - Package name: `com.wakebox.app`
   - SHA-1: الذي نسخته أعلاه
   لا تحتاج لنسخ رقمه إلى الكود، يكفي أن يكون موجوداً.

3. **Web client ID**: Firebase console ← Authentication ← Sign-in method ← Google ← Web SDK configuration
   ← انسخ **Web client ID**، والصقه في `Fb.java`:
   `public static final String GOOGLE_WEB_CLIENT_ID = "....apps.googleusercontent.com";`
   (ليس سرياً. يبقى فارغاً = الزر الأصلي مطفأ وتبقى طريقة الرمز.)

4. تأكد أن مزود Google مفعّل في Authentication ← Sign-in method.

## ملاحظات
- `minSdk` بقي 16. الزر الأصلي يشتغل على أندرويد 5+ فقط، وما دون ذلك يستعمل الرمز. (manifest فيه `tools:overrideLibrary`، وإذا فشل البناء برسالة عن مكتبة فأضف اسمها هناك أو ارفع `minSdk` إلى 21.)
- إذا فشل الزر الأصلي لأي سبب غير إغلاق المستخدم للنافذة، السبب يُكتب في السجل (AppLog) ثم تُفتح طريقة الرمز.
