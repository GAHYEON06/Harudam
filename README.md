# 하루담 (Harudam)

Kotlin/Jetpack Compose Android 여행 일정 앱입니다. Android Studio에서 **`Harudam2` 폴더**를 열어 주세요.

## 현재 기능

- `edu.sswu.harudam` 패키지 및 앱 ID.
- Firebase 이메일 회원가입·로그인과 Google 로그인 연결. 사용자 프로필은 기존 Firebase 연결을 유지합니다.
- 여행·장소·일정은 Room 2.8.5(SQLite)에 기기별로 저장합니다. Firebase UID별로 구분하며, 일정 전체 저장과 중복 요청 방지를 트랜잭션으로 처리합니다.
- 네이버·Google 지도 개별 장소 링크 가져오기 및 사용자 확인 후 추가.
- 일반 HTTP/HTTPS 웹사이트 링크 공유·붙여넣기. 사이트 제목·도메인·원문 URL을 표시하고, 여행 만들기·일정·결과 화면에서 사이트를 열 수 있습니다.
- 원본 공유 링크는 최대 8,192자, 지도 서비스의 이동 주소는 최대 32,768자까지 처리합니다. 미리보기를 가져오지 못하면 원본 링크와 경고를 확인하고 링크 이름을 수정해 추가할 수 있습니다.
- Android 공유 메뉴에서 Harudam으로 텍스트 링크를 받을 수 있습니다. 로그인 전 수신한 링크는 로그인 후 편집 화면으로 전달하며, 사용자가 추가를 눌러야 미리보기를 요청합니다.
- 앱 내 Google 지도와 장소 번호 마커를 지원합니다. 지도용 Cloud 설정과 비공개 API 키 설정이 필요합니다. 장소별 카테고리 표시는 사용하지 않습니다.
- 일반 사이트를 장소 주소나 좌표로 해석하지 않습니다. 지도 페이지 접근 제한·정보 부족 시 직접 입력할 수 있습니다.

## 실행

1. Android Studio에서 `Harudam2`를 엽니다.
2. 프로젝트에 지정된 Android SDK 37 및 Gradle 호환 JDK를 설치하고 Gradle 동기화를 실행합니다. `local.properties`의 SDK 경로는 각 PC에서 생성합니다.
3. `app/google-services.json`에 포함된 Firebase Android 클라이언트는 앱 설정입니다. 관리자 서비스 계정이나 Firebase CLI 로그인 정보는 저장소에 포함하지 않습니다.
4. Google 로그인은 설치 APK 서명의 SHA 인증서가 Firebase에 등록되어 있어야 합니다. 다른 PC의 debug 서명이나 release 서명을 사용할 때 해당 SHA와 OAuth 설정을 확인하세요.
5. 앱을 실행하고 로그인합니다. 여행 이름·날짜를 입력한 뒤 지도/사이트 링크를 추가하거나 브라우저에서 `공유 → Harudam`을 선택합니다.

```powershell
Set-Location Harudam2
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
```

APK: `Harudam2/app/build/outputs/apk/debug/app-debug.apk` (빌드 후 생성).

## 저장 방식과 범위

여행 저장과 링크 미리보기는 Firebase Cloud Functions를 호출하지 않습니다. 이를 사용하기 위해 Functions 배포나 Blaze 요금제 변경이 필요하지 않습니다. 로그인과 프로필은 Firebase 연결을 사용하고, 웹사이트 미리보기는 인터넷이 필요합니다.

여행은 현재 기기에 저장되며 다른 기기와 자동 동기화하지 않습니다. 기존 Firestore 여행을 자동으로 가져오는 기능도 포함하지 않습니다. 사이트 제목을 가져오지 못하면 도메인 이름으로 미리보기를 표시하고 제목을 수정할 수 있습니다. 사이트 열기는 사용자가 누를 때 외부 브라우저로 실행합니다.

## 검증 기록

2026-12-01 현재 로컬 소스 기준:

- Android 앱·계측 테스트 APK 빌드 성공, lint 오류 0개 (경고 43개).
- 에뮬레이터 계측 테스트 34개 통과: Room 영속 저장/계정 분리/원자성/재시도, 지도 링크 파싱, 일반 웹 링크·공유 수신·화면 복원 등.
- 별도 opt-in 네트워크 테스트 1개 통과: `https://example.com/`의 실제 제목 `Example Domain` 확인.
- 실제 Android `ACTION_SEND` 요청이 앱의 URL 입력칸에 전달되는 화면 확인.

일반 검증은 `WebLinkLivePreviewTest`를 제외한 계측 테스트를 실행하세요. 네트워크 smoke test는 `webPreviewNetwork=true` 계측 인자를 명시할 때만 동작합니다. Google 계정의 전체 OAuth 로그인 과정과 모든 외부 지도 링크의 성공을 위 테스트 결과로 보장하지 않습니다.

## 기존 서버 코드

`Harudam2/backend`에는 기존 Firebase Functions·Firestore 규칙·에뮬레이터 테스트 소스를 보관했습니다. 현재 Android 여행 기능의 필수 실행 경로가 아닙니다. 서버 실행 안내는 해당 폴더의 README를 참고하세요. 이 소스 업로드로 운영 Firebase 설정·규칙·결제·데이터를 변경하지 않습니다.

## Google 지도 설정

1. Google Cloud 프로젝트에서 결제 계정 연결 상태를 확인하고 Maps SDK for Android를 활성화합니다. Firebase 로그인 설정과 별도로 필요한 설정입니다.
2. Android Maps 전용 키를 만들고 API 제한을 Maps SDK for Android로, 앱 제한을 `edu.sswu.harudam`과 설치 APK의 서명 SHA-1로 지정합니다. Firebase용 기존 키를 재사용하지 않습니다.
3. Android Studio가 생성한 `Harudam2/local.properties`에 `MAPS_API_KEY=발급받은키`를 추가합니다. `MAPS_API_KEY` 환경변수 또는 비공개 Gradle 속성으로도 주입할 수 있습니다. 실제 키와 local.properties는 Git에 올리지 않습니다.
4. 앱을 다시 빌드합니다. 키가 없으면 SDK를 초기화하지 않고 지도 설정 안내와 외부 Google 지도 열기를 제공합니다.

지도는 저장된 좌표를 우선 사용하며, 좌표가 없는 장소는 확인된 주소가 있을 때 기기의 주소 변환 서비스를 사용할 수 있습니다. 사이트 제목이나 장소 이름만으로 임의 위치를 만들지 않습니다. 위치가 확인되지 않은 항목은 마커를 만들지 않으며 원문 지도 링크를 열 수 있습니다. 카테고리 필드는 기존 저장 데이터 호환을 위해 남아 있지만 신규 장소는 분류하지 않고 화면에도 분류를 표시하지 않습니다.
