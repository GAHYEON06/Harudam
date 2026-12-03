# 수정된 프론트엔드 기능 연결

## 기준

- 백엔드 기준: `BE`의 `475b1bb6aa96e7ec7f8d89d5a3d76ca4fe412538`
- 최신 화면 기준: `feature/fe-ui-update`의 `11305802b67cbf2487eaf53053b44c04613d5cbf` (2026-12-03)
- `FE`, `feature/fe-ui-update`, `main` 원격 브랜치는 변경하지 않습니다.
- 최신 화면 중 필요한 7개 파일을 BE 작업본에 반영하고 데이터 연결을 추가했습니다. 프론트 브랜치 전체 병합은 하지 않았습니다.

## 기능과 저장 경로

| 화면 기능 | 구현 |
| --- | --- |
| 장소 검색 | `TravelViewModel.searchPlaces` → `TravelRepository.searchPlaces` → `PlaceSearchService` → Photon `/api/` |
| 검색 결과 추가 | 실제 검색 결과의 이름·주소·좌표·OSM 원문 URL을 선택 후 `TripDraft`에 포함 |
| 여행 생성/목록/삭제/일정 | 기존 계정별 Room 저장과 버전 검사·트랜잭션 유지 |
| 생성 화면 지도 | 기존 `TripGoogleMap` 컴포넌트로 검색 결과 좌표 표시 |
| 날짜별 메모 저장 | `TravelViewModel.saveDailyMemo` → `TravelRepository` → `LocalTravelStore.saveDailyMemo` |
| 메모 공유 | DB에서 읽은 `TravelTrip.dailyMemos`를 공유 이미지 입력에 전달 |
| 이미지 공유 | 최신 FE의 `TripShareExporter`와 FileProvider 사용. 날짜 선택·메모 포함 여부·여러 장 분할 지원 |

## 검색

검색 버튼을 명시적으로 눌렀을 때만 요청합니다. 2~100자 검색어, 최대 8개 결과, 15초 요청 제한, 응답 최대 512KiB, 5분 캐시(최대 32개 검색어), 직렬 요청과 최소 1초 요청 간격을 적용했습니다. 검색어 변경 후 도착한 이전 결과는 화면에서 무시하며 새 검색과 로그아웃은 이전 요청을 취소합니다.

좌표 범위를 벗어나거나 이름·OSM 식별자가 없는 항목은 제외합니다. 실패하거나 결과가 없으면 안내하며 입력한 검색어로 가짜 장소를 만들지 않습니다. 검색 결과를 선택해야 여행 장소가 됩니다. 제공자의 OSM 식별자로 중복을 확인합니다.

Photon 공용 데모는 API 키·과금 계정 없이 사용할 수 있으나 사용량 제한과 가용성 제약이 있습니다. 운영 규모가 커지면 자체 Photon 또는 계약된 검색 제공자로 변경해야 합니다. 한국 지역별 장소 정보의 충실도는 OSM 데이터에 따릅니다. 검색어는 Photon에 전송하고, 기기 위치나 Firebase UID는 보내지 않습니다.

- 공식 안내: https://github.com/komoot/photon
- API 문서: https://github.com/komoot/photon/blob/master/docs/api-v1.md

## 메모와 DB 업그레이드

Room DB를 1 → 2 버전으로 올리고 `daily_memos(tripId, date, text)` 테이블을 추가합니다. 기존 테이블은 삭제하지 않습니다. 여행 삭제 시 외래 키의 CASCADE로 메모도 삭제합니다. 메모 저장은 여행 소유자·여행 기간·1,000자 제한·여행 버전을 검증하고 트랜잭션으로 반영합니다. 메모 저장 후 버전과 모델을 다시 읽습니다. 빈 메모는 빈 문자열로 저장해 기존 메모의 재수입을 막습니다.

수정된 FE에서 먼저 사용한 `harudam_daily_memos` SharedPreferences가 있으면 여행을 열 때 현재 계정의 소유 여행인지 확인한 뒤 이관합니다. 이미 DB에 저장된 날짜는 덮어쓰지 않습니다. DB 반영 이후 해당 기존 preference를 제거합니다. 여행 기간을 줄일 때 새 기간 밖의 일정이나 메모가 있으면 삭제 대신 오류를 반환합니다.

## 실행과 검증

Android Studio에서 `Harudam2`를 엽니다. 기존 Firebase Auth 설정을 그대로 사용합니다. 여행·일정·메모는 기기 내부 저장이며 Cloud Functions 배포나 요금제 변경은 필요 없습니다. 기기 간 동기화나 공동 편집, 공유 링크로 여행을 가져오는 기능은 이번 이미지 공유 기능에 포함되지 않습니다.

```powershell
Set-Location Harudam2
.\gradlew.bat '-Pandroid.overridePathCheck=true' :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug :app:testDebugUnitTest
.\gradlew.bat '-Pandroid.overridePathCheck=true' :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=edu.sswu.harudam.FrontendBackendTest,edu.sswu.harudam.PlaceSearchServiceTest,edu.sswu.harudam.TravelBackendIntegrationTest,edu.sswu.harudam.UpdatedFrontendFlowTest'
```

`android.overridePathCheck`는 Windows 한글 경로에서만 필요한 실행 옵션입니다. 로컬 `local.properties`의 SDK 경로는 각 컴퓨터에 맞게 지정합니다.

새 계측 테스트는 메모 보존·권한·잘못된 날짜/길이·수정 충돌·기존 메모 이관·DB 버전 1 업그레이드·여행 삭제·이미지 분할·메모 포함 선택·FileProvider URI·검색 결과 파싱/캐시/오류·화면 입력→검색→추가→생성·메모 저장→재열기→공유 미리보기를 확인합니다. 검색 자동화에는 주입한 HTTP 응답을 사용하며 실제 제공자 검색 성공과 구분합니다.


## 이번 실행 결과

- 앱 APK와 계측 테스트 APK 빌드 성공.
- lint: 오류 0개, 경고 54개, 힌트 2개. 라이브러리 버전 카탈로그·기존 UI 접근성 등 경고는 남아 있습니다.
- 순수 JVM 테스트 10개는 컴파일 산출물을 JUnitCore로 직접 실행해 통과했습니다. 이 PC의 Gradle `testDebugUnitTest` 실행기는 Windows 경로 인수 오류(`Could not find or load main class Files\Git\cmd;C:\Program`)로 실행에 실패했습니다. 이 결과를 Gradle task 성공으로 기록하지 않습니다.
- 실제 Photon 서버에 `경복궁`을 조회해 장소명·OSM ID·좌표가 반환되는 것을 확인했습니다. 앱 자동화 검색 테스트는 주입된 응답을 사용합니다.
- 검증 대상은 에뮬레이터이며 실제 휴대전화와 실제 계정 로그인을 새로 검증한 결과는 아닙니다.
- 변경 반영 대상은 `BE` 브랜치입니다. `FE`, `feature/fe-ui-update`, `main`은 수정하지 않습니다.

- 최종 계측 검증: 고유 테스트 15개 항목 성공. 마지막 일괄 실행에서 저장·검색·마이그레이션·이미지·여행 회귀·검색 화면 14개가 통과했고, 메모 화면 1개는 Espresso가 모달의 기본 창 포커스를 기다리다가 실패했습니다. 메모 화면 테스트를 Compose 버튼 의미 동작으로 수정한 뒤 DB 저장·재열기·체크박스 켜짐·공유 미리보기까지 독립 재실행하여 `OK (1 test)`를 확인했습니다. 15개가 마지막 단일 실행에서 동시에 통과했다고 기록하지 않습니다.
- 메모리 부족으로 발생한 에뮬레이터 시작 실패는 앱 정상 실행을 별도로 확인하고 재실행했습니다. 완료 후 작업용 에뮬레이터는 종료했습니다.
