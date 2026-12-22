# 봇다이얼 · Bot Dial

BOOX Leaf 1세대를 위한 흑백 AI 통화 대시보드. Grok Bot 연락처, ChatGPT Dot, Claude Duet, 일반 ChatGPT·Grok·Claude 음성 대화 바로가기를 한 화면에서 엽니다.

[설치용 APK 받기](https://github.com/mulsae/leaf-call-center/releases) · [GPL v3 라이선스](LICENSE)

## Android 호환성

대시보드는 BOOX Leaf 1세대의 **Android 10(API 29)** 부터 설치할 수 있습니다. 각 서비스에 로그인하고, 사용 중인 계정에서 음성 기능이 활성화되어 있어야 합니다.

| 항목 | Leaf에서 사용하는 방법 |
| --- | --- |
| Grok Bot | Play 스토어의 공식 앱을 열거나, 추가한 봇의 채팅을 엽니다. 각 봇을 개별 카드로 추가할 수 있습니다. 공식 앱은 Android에서 개별 봇과 실시간 음성 대화를 지원합니다. |
| ChatGPT Dot | 최신 ChatGPT 앱에서 Dot 탭이나 사이드바를 엽니다. 처음에는 공식 앱에서 Dot을 설정하세요. 모바일 웹에서는 Dots가 지원되지 않습니다. |
| Claude Duet | 앱이 설치된 기기에서는 앱을 열고, Leaf에서는 보통 `claude.ai/duet`로 연결됩니다. 확인한 Android 배포본은 Android 12L 이상입니다. 웹에서 사용할 수 있는 기능은 브라우저와 계정에 따라 달라집니다. |
| 일반 음성 대화 | ChatGPT·Grok·Claude 앱의 음성 모드를 사용합니다. 앱이 없으면 해당 서비스 웹사이트가 열립니다. 웹의 음성 지원 여부는 서비스와 기기에 따라 달라집니다. |

공식 앱은 Leaf의 Play 스토어에서 업데이트할 수 있습니다. BOOX 펌웨어와 계정에 따라 설치 가능한 앱 버전이 다를 수 있습니다.

- [BOOX Leaf 1세대 사양](https://onyxboox.com/files/manuals/BOOX_Leaf_User_Manual_%2820211126%29.pdf#page=126)
- [Grok Bot Android 앱과 음성 채팅](https://docs.grok.com/grok-bot/mobile) · [봇 딥 링크](https://docs.grok.com/grok-bot/deep-links)
- [ChatGPT Dot Android 설정](https://help.openai.com/en/articles/20001530-getting-started-with-your-dot) · [ChatGPT Voice](https://help.openai.com/en/articles/20001274-chatgpt-voice)
- [Claude Duet 공식 안내](https://support.claude.com/en/articles/17631495-get-started-with-claude-duet) · [Duet 배포본의 Android 버전](https://apkcube.com/claude-duet/com.anthropic.aibo) · [일반 Claude 음성 모드](https://support.claude.com/en/articles/11101966-use-voice-mode)

## 설치하고 사용하기

1. Releases의 버전이 적힌 APK(예: `bot-dial-v0.7.3.apk`)를 BOOX에 옮겨 파일 관리자에서 설치합니다. 설치한 버전은 앱의 **설정** 맨 아래에서 확인할 수 있습니다. Android가 요청하면 파일을 연 앱에 앱 설치를 허용합니다.
2. Grok Bot의 Android 공유 메뉴에서 **봇다이얼에 Grok Bot 추가**를 선택하면, 링크에서 읽은 봇 ID가 입력된 등록 화면이 열립니다. **공유 → 링크 복사**가 보이는 경우 대시보드의 **봇 추가**에 붙여넣거나 ID를 직접 입력해도 됩니다. 카드 표시 이름을 입력하고 저장하세요.
3. 자동으로 통화 버튼을 누르는 기능이 필요하면 **설정 → 접근성 설정**에서 **봇다이얼 통화 버튼** 서비스를 켭니다. **연결 대기**는 Android에서 서비스가 켜져 있으며 실제 연결을 기다리는 상태입니다. 접근성을 끈 상태에서도 바로가기를 사용할 수 있습니다.
4. Grok Bot 연락처와 Dot에서 자동 시작을 쓰려면 공식 채팅 화면에 표시되는 이름을 등록합니다. Dot은 **설정 → 통화 버튼 이름 편집 → ChatGPT Dot**에서 먼저 누를 탭 이름도 지정할 수 있습니다.
5. Grok Bot 통화 연결이 확인되면 봇다이얼의 **통화 상태**에 **끊기**가 나타납니다. 대시보드 카드나 버튼을 누르면 화면이 전환되기 전에 색이 바뀝니다. 다른 음성 서비스의 통화는 해당 공식 앱에서 종료할 수 있습니다.
6. 등록한 봇 카드를 **길게 누른 뒤 얼굴 사진**을 선택하면 현재 얼굴을 미리 보고 기기의 사진을 고를 수 있습니다. 새 봇을 등록할 때는 **저장 후 사진 선택**을 누르면 파일 선택이 바로 열립니다. Grok Bot에 올렸던 이미지가 파일로 있다면 같은 사진을 선택할 수 있습니다.
7. 같은 메뉴의 **홈 화면에 추가**를 누르면, 바로가기 추가를 지원하는 Android 홈 앱에서 봇 카드를 별도 아이콘으로 고정할 수 있습니다. 아이콘을 탭하면 봇다이얼의 해당 봇 카드를 누른 것과 같은 동작을 합니다.
8. 등록한 봇 카드를 길게 눌러 **즐겨찾기 추가**를 선택하면 화면 상단에 표시됩니다. 같은 메뉴의 **순서 위로**와 **순서 아래로**는 같은 그룹 안에서 순서를 바꿉니다.
9. **설정 → 연락처 → 기본 Grok Bot 카드 표시**를 끄면 기본 봇 목록 카드를 숨길 수 있습니다.
10. **설정 → 화면 → 화면 켜짐 유지**를 켜면 봇다이얼을 보는 동안 자동으로 화면이 꺼지지 않습니다.

### 자동 통화 버튼

통화를 시작할 때 앱과 채팅방이 열릴 때까지 최대 60초까지 기다립니다. 채팅방 이름이나 이동할 탭을 설정했다면 해당 화면을 확인한 뒤 버튼에 최대 18초를 따로 줍니다. 시작과 끊기 버튼이 화면에서 정확히 한 번 일치할 때만 누릅니다. 봇다이얼로 돌아오면 자동 시도를 취소합니다. 공식 앱의 버튼 이름이 달라지면 설정에서 수정할 수 있습니다. 로그인, 빈 메시지 입력창, 마이크 권한이 먼저 필요한 경우에는 공식 앱에서 완료하세요.

**설정 → 최근 통화 버튼 진단**에서 앱을 연 방식, 공식 앱 화면 감지 결과, 채팅 이름 일치 여부, 일치한 버튼의 수를 확인할 수 있습니다. 진단은 최근 시도 한 건을 현재 앱 실행 중에 표시합니다.

**설정 → 통화 중 봇다이얼로 복귀**를 켜면 Grok Bot 통화가 연결될 때와 끝날 때 대시보드로 돌아옵니다. 봇다이얼에서 시작한 통화를 Grok Bot 화면에서 직접 끊어도 종료를 확인하면 돌아옵니다. 봇다이얼의 끊기 버튼으로 종료를 요청한 뒤 공식 앱에서 결과를 확인할 수 없으면 대시보드에 **상태 확인 필요**를 표시합니다. 이 설정은 기본으로 꺼져 있습니다. 봇다이얼 화면에서 통화를 계속하려면 Grok Bot과 기기가 백그라운드 음성 통화를 유지해야 합니다.

Grok Bot에서 통화 상태 이름과 끊기 버튼을 함께 확인하면 대시보드에 **연결 확인**과 경과 시간이 표시됩니다. 연결 중에는 시간을 시작하지 않습니다. 앱 버전이나 언어에 따라 **설정 → 통화 버튼 이름 편집 → Grok Bot → 연결 상태 이름**에서 표시를 맞출 수 있습니다. 경과 시간은 처음 연결 화면을 확인한 때부터 계산하며 5초마다 갱신합니다. Grok Bot이 백그라운드에 있는 동안에는 마지막으로 확인한 상태를 표시합니다. 공식 앱의 통화 기록에는 실제 통화 길이가 표시됩니다. [Grok Bot 통화 안내](https://docs.grok.com/grok-bot/chat-and-collaboration)

**설정 → 백그라운드 통화 종료 감지**에서 Android 알림 접근을 켜면, 연결된 Grok Bot 통화의 진행 중 통화 알림을 Grok Bot이 직접 제거했을 때 대시보드가 통화 종료로 바뀝니다. Grok Bot 버전이 이 알림을 제공해야 하며 Android 10의 저RAM 구성에서는 시스템이 알림 접근을 제한합니다. 알림의 앱 이름, 통화 유형, 게시 시각 및 제거 이벤트만 사용합니다. [Android 알림 리스너 문서](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

Grok Bot 바로가기는 Android 앱의 `grokbot://app/v1/agent?id=…` 링크로 대화를 엽니다. 이 경로는 공개 API 문서에 없어서 앱 업데이트에 따라 달라질 수 있습니다. 봇 링크로 이동하기 어려우면 기본 Grok Bot 카드에서 봇을 선택할 수 있습니다. Duet 카드는 앱 또는 웹 연결을 제공합니다. [Android 딥 링크 사용 사례](https://www.reddit.com/r/GrokBot/comments/1wz4izz/psa_home_screen_shortcut_to_a_specific_bot_android/)

봇다이얼은 인터넷 권한을 요청하지 않습니다. 마이크 권한은 **소리로 보내기**와 **소리로 받기**에서 상대 기기의 신호를 확인할 때만 요청합니다. 전송음은 메모리에서 처리하며 녹음 파일을 만들지 않습니다. 봇 ID, 표시 이름, 버튼 이름과 선택한 얼굴 사진의 썸네일은 기기에 저장하며 공식 앱의 계정, 음성, 채팅 기록은 해당 서비스가 관리합니다.

## 설정 옮기기

**설정 → 설정 옮기기**에서 파일로 보내거나 소리로 보낼 수 있습니다. 봇 목록, 새 봇의 즐겨찾기와 순서, 통화 버튼 이름, 대시보드 복귀 설정을 옮길 수 있습니다. 받는 기기의 기존 봇과 얼굴 사진은 유지됩니다.

1. **파일로 옮기기**는 원본에서 **파일로 보내기**를 눌러 JSON을 저장한 뒤, 받는 기기에서 **파일에서 받기**로 그 파일을 엽니다.
2. **소리로 옮기기**는 두 기기 모두 v0.7.2 이상으로 업데이트하세요. 받는 기기에서 **소리로 받기**를 눌러 **수신 준비됨**을 확인합니다. 두 기기의 미디어 볼륨을 켜고 가까이 둔 뒤 원본에서 **소리로 보내기 → 보내기**를 누릅니다. 받는 기기는 전송 신호를 감지하면 진행 상태를 바꿉니다. 확인 응답이 없으면 해당 구간만 다시 보내고, 수신기는 최종 SHA-256이 일치하면 받은 설정을 보여줍니다.
3. 받는 기기에서 **적용**을 누르면 새 연락처와 통화 설정이 반영됩니다. 설정이 소리 전송 한도를 넘으면 파일로 옮길 수 있습니다.

## 전자잉크와 래퍼 범위

대시보드는 고대비 흑백, 큰 터치 영역, 정적인 카드로 구성했습니다. 글꼴 배율이 높거나 가로폭이 좁으면 한 열로 표시합니다. Leaf에서 대시보드는 일반 새로 고침 모드를 사용하고, 공식 앱의 가독성은 **E Ink Center → 앱 최적화**에서 글자 굵기, 밝은 배경, 앱별 새로 고침으로 조정할 수 있습니다. [Leaf E Ink Center 설명서](https://onyxboox.com/files/manuals/BOOX_Leaf_User_Manual_%2820211126%29.pdf#page=12) · [BOOX 앱 최적화 도움말](https://booxsupport.zendesk.com/hc/en-us/articles/10701299044372-App-Optimization)

카드는 Android 목록에서 행을 재사용하며, 얼굴 사진은 화면에 보일 때 작은 썸네일로 불러옵니다. 연락처와 공식 앱 연결 상태가 같으면, 통화나 설정에서 돌아올 때 이전 목록과 스크롤 위치를 재사용합니다.

다른 앱의 화면을 포함하는 Android Activity Embedding은 Android 13부터 가능하며, 대상 앱의 허용이 필요합니다. 이 프로젝트는 공식 앱으로 전환하고 웹 연결은 기기의 브라우저에서 처리합니다. 공개 음성 API를 쓰면 전자잉크 전용 통화 화면을 만들 수 있습니다. Dot이나 Grok Bot 계정의 기존 세션을 여는 기능은 해당 제품의 별도 연동이 필요합니다. [Android Activity Embedding](https://developer.android.com/develop/ui/views/layout/activity-embedding)

## 소스에서 빌드

앱 소스는 Kotlin입니다. JDK 17, [Kotlin 2.0.21 컴파일러](https://github.com/JetBrains/kotlin/releases/tag/v2.0.21), Android SDK Platform 35, Build Tools 35.0.0과 Bash가 필요합니다.

```sh
sdkmanager "platforms;android-35" "build-tools;35.0.0"
export ANDROID_SDK_ROOT=/path/to/android-sdk
export KOTLIN_HOME=/path/to/kotlinc
./build.sh
adb install -r dist/bot-dial-v0.7.3-debug.apk
```

개인 서명 키를 쓰려면 `LEAF_KEYSTORE`, `LEAF_KEY_PASS_FILE`을 설정하세요. 키의 별칭은 기본 `leaf-call-center`이며 `LEAF_KEY_ALIAS`로 지정할 수 있습니다. 배포 APK를 자체 빌드로 교체하려면 Android의 서명 확인에 따라 기존 설치를 먼저 제거해야 할 수 있습니다. 제거하면 로컬 설정도 삭제됩니다.

## 라이선스

프로젝트 소스와 자체 리소스는 **GPL-3.0-only**로 제공됩니다. 릴리스 태그에 해당 APK의 전체 빌드 소스가 들어 있습니다. APK에 포함되는 [Kotlin 표준 라이브러리](https://github.com/JetBrains/kotlin/tree/v2.0.21/libraries/stdlib)는 Apache 2.0으로 제공되며 라이선스와 고지는 APK의 `META-INF`에 있습니다.

Android 벡터 리소스로 변환한 Lucide 0.525.0 아이콘의 ISC·MIT 라이선스는 저장소와 APK에 포함되어 있습니다. [Lucide 라이선스 원문](licenses/LUCIDE-LICENSE.txt)
