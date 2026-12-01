# Harudam Firebase backend

현재 Android 앱은 여행·장소·일정을 Room(SQLite)에 저장하고, 링크 미리보기는 앱에서 처리한다. 이 폴더는 별도로 보관한 기존 서버 구현이며 현재 Android 여행 기능에서 호출하지 않는다.

아래 서버 구현을 독립적으로 사용하는 경우 `asia-northeast3`의 인증 필수 Callable `travelApi`를 제공한다.
`trips/{tripId}` 문서 안에 places 배열을 저장하며 Android의 여행 직접 쓰기는 차단한다.
이 폴더는 기존 BE 소스에서 필요한 파일만 복사한 별도 로컬 작업본이다.

## 실행

Node.js 22와 Firebase CLI, Firestore Emulator용 Java가 필요하다.

```powershell
Set-Location backend/functions
npm ci
npm run test:unit
Set-Location ..
firebase emulators:start --project mobile-pg-b27d4 --only auth,firestore,functions
```

Android의 google-services.json 프로젝트 ID와 Emulator 실행 project ID가 같아야 한다.
Android Emulator 호스트는 10.0.2.2이다. 현재 Android의 Firebase 에뮬레이터 옵션은 Auth와 프로필용 Firestore만 연결하며, 여행 데이터는 계속 기기 내부 Room을 사용한다. Functions 연결은 서버 전용 통합 테스트에서 별도로 구성한다.

## 통합 검증

프로덕션에 접근하지 않는 demo 프로젝트에서만 통합 테스트를 수행한다.

```powershell
./local.ps1 -Action test
```

`test:unit`은 모의 네트워크와 Firestore 트랜잭션 대역으로 검사한다.
`testbackend.js`는 Auth/Functions/Firestore Emulator를 통한 실제 로컬 통합 검사다.
실제 네이버 장소 추출 성공 또는 운영 배포 완료를 뜻하지 않는다.

## 일정 전체 저장 계약

```json
{
  "action": "saveSchedule",
  "requestId": "new-unique-id-per-operation",
  "tripId": "trip-id",
  "expectedVersion": 1,
  "schedules": {
    "2026-12-01": ["place-b", "place-a"],
    "2026-12-02": ["place-c"]
  }
}
```

여행의 모든 장소를 정확히 한 번씩 기간 내 날짜에 배정해야 한다.
배열 순서가 방문 순서다. 장소가 없거나 미배정/중복/다른 여행 장소/기간 밖 날짜이면 전부 거절한다.
기존 소유자 검사, expectedVersion, requestId 중복 방지 트랜잭션을 그대로 사용한다.
장소 note/visitTime은 보존한다. 성공 응답은 tripId와 새 version이다.
동일 요청 재전송에는 동일 requestId와 정확히 동일 payload를 사용한다.

운영 반영은 별도 Firebase 배포가 필요하며 이 작업에서는 배포하지 않는다.
