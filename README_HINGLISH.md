# Deepshii Native Android APK — Simple Guide (Hinglish)

Is folder mein poora real **Native Android (Kotlin)** project hai jo phone mein install hone ke baad:
- Sab apps & phone permissions mangta hai (Mic, Contacts, Phone Call, Answer Call, SMS, Camera/Flashlight, Alarm, Accessibility, Notification Access, Overlay, Battery Unrestricted).
- Phone door rakhne par bhi `"Deepshii sun"` sunta hai aur `"Haan sir, bolo!"` bolta hai.
- Incoming call aate hi caller ka naam bolta hai aur bolne par `"utha lo"` / `"cut kar do"` / `"busy msg bhej do"` karta hai.
- Bolne par real Call lagata hai, SMS / WhatsApp message bhejta hai, Flashlight/Silent/Volume/Alarm/Apps control karta hai.

## APK Kaise Banaye (2 Aasan Tarike)

### Tarika 1: Bina Laptop Ke (GitHub Se Seedha APK Download)
1. GitHub pe ek naya empty repository banao (jaise `deepshii-apk`).
2. Is `.zip` ko unzip karke saari files (`.github` folder samet) us repo mein upload kar do.
3. GitHub ke **Actions** tab mein jao — 3 minute mein **Deepshii-Assistant-APK** green tick ke saath ready milega.
4. Click karke `app-debug.apk` download karo aur apne phone mein install karo.

### Tarika 2: Android Studio (Laptop / PC Par)
1. Android Studio kholo -> **Open** -> ye folder select karo.
2. Gradle sync hone do.
3. Upar **Build -> Build Bundle(s) / APK(s) -> Build APK(s)** dabao.
4. Jo `app-debug.apk` mile usko phone mein bhej kar install karo.

## Phone Mein Install Karne Ke Baad
1. App kholo aur **1. Sab Phone Permissions Do** dabao -> sab Allow karo.
2. **2. Accessibility On** -> Deepshii ko ON karo (WhatsApp auto-send & apps control ke liye).
3. **3. Notification Access** -> Deepshii ko ON karo (messages padhne ke liye).
4. **4. Display Over Other Apps** aur **5. Battery Unrestricted** ON karo.
5. **Deepshii Chalu Karo** dabao — bas! Ab phone door rakh ke bolo `"Deepshii sun"`.
