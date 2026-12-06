# 문자 릴레이 (sms-relay)

받은 문자 중 규칙(발신자·키워드)에 맞는 것을 다른 번호로 자동 전달하는 개인용 안드로이드 앱. 광고 없음, 외부 라이브러리 없음.

## 전달 경로
- **SMS**: `SmsReceiver`가 문자 수신(`SMS_RECEIVED`)을 직접 받음
- **LMS/MMS, RCS 비즈메시지, 채팅+**: `NotifService`가 삼성/구글 메시지 앱 알림을 읽음
- 두 경로가 같은 문자를 잡으면 본문 기준으로 10분간 중복 제거

## 빌드 / 설치
```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
echo "sdk.dir=/opt/homebrew/share/android-commandlinetools" > local.properties
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 권한 (직접 설치한 앱은 "제한된 설정"이라 adb로 주는 게 편함)
P=com.local.smsrelay
adb shell pm grant $P android.permission.RECEIVE_SMS
adb shell pm grant $P android.permission.SEND_SMS
adb shell dumpsys deviceidle whitelist +$P
# 재설치 후 알림 리스너는 끊겼다 다시 붙여야 함
adb shell cmd notification disallow_listener $P/$P.NotifService
adb shell cmd notification allow_listener $P/$P.NotifService
```

## 규칙 팁
- RCS 비즈메시지는 발신자가 번호 대신 브랜드 이름(예: `신한카드`)으로 보일 수 있음 → 발신자 칸에 번호와 이름을 같이 적기
- 앱의 "최근 감지한 메시지"에서 발신자가 어떻게 찍혔는지, 왜 전달 안 됐는지 확인 가능
- 진단 로그: `adb logcat -s SmsRelay`

## 한계
- 메시지 앱 알림이 꺼져 있으면 알림 경로(장문·RCS)는 동작하지 않음
- Play 스토어 배포 불가(문자 권한 정책). APK 직접 설치용
