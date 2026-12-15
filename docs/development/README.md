# 지금 하나 개발 안내

## 앱이 커져 온 순서

| 단계 | 결정 | 다음 수정에도 지킬 동작 |
|---|---|---|
| 할 일 하나에 집중 | v1.2 APK에서 출발해 네이티브 Android 앱으로 재구성했다. 타이머에 이어 미지정과 항목별 스탑워치를 추가했다. | 완료 체크, 집중 해제, 측정 일시정지는 서로 다른 동작이다. 항목을 바꾸어도 누적 시간은 보존한다. |
| 목록 정리 | 항목 드래그, 분류 관리, 휴지통을 도입했다. | 완료한 항목을 아래에 모아도 기준 순서를 보존한다. 분류 순서가 바뀌어도 항목의 소속은 ID로 유지한다. |
| 날짜가 있는 기록 | 월간 달력, 날짜별 목록, 자동 저장 편집기를 연결했다. | 월을 넘길 때는 날짜 영역만 움직인다. 여러 날 일정은 시작일부터 종료일까지 보인다. 미분류 탭을 숨겨도 ‘모두’에서 해당 일정을 볼 수 있다. |
| 기기 밖으로 데이터 옮기기 | 전용 백업 DB로 체크리스트와 캘린더를 함께 내보내고 가져온다. | 복원 전 검증과 교체 확인을 거친다. 취소·오류 때 기존 데이터를 보존하고, 예전 백업에 없는 설정은 기본값으로 읽는다. |
| 날짜 없는 기록 | 공통 편집기에 노트용 모드를 추가하고, 하위 폴더·최근 메모·즐겨찾기를 연결했다. | 캘린더 메모 폴더는 같은 일정을 연다. 일반 메모와 폴더는 백업 형식 2부터 함께 저장하며 형식 1을 가져올 때 기기의 노트를 보존한다. |

## 구현 위치

Kotlin 소스는 [focuswallpaper](../../app/src/main/java/com/adastra/focuswallpaper/), 회귀 테스트는 [test](../../app/src/test/java/com/adastra/focuswallpaper/)에 있다.

| 작업 | 먼저 볼 파일 | 관련 동작 |
|---|---|---|
| 체크리스트·설정 | `MainActivity.kt`, `Store.kt`, `TaskOrder.kt`, `TaskDragReorder.kt` | 첫 줄 체크박스, 프리셋과 목록별 템플릿, 별도의 고정 카드, SharedPreferences의 기준 순서와 드래그 |
| 할 일 루틴 | `TaskRoutine.kt`, `TaskRoutineEditor.kt`, `MainActivity.kt`, `TaskOrder.kt` | 설정일 기준 반복, 짧은 달 처리, 기기 현지 날짜 변경 시 완료 체크 해제 |
| 목록·분류 전환 | `CategoryStrip.kt`, `CategoryOrderControls.kt`, `StartupSelection.kt` | 두 화면의 공통 조작, 첫 실행과 탭 복귀의 선택 차이 |
| 집중·기기 연동 | `TimerState.kt`, `TimerEngine.kt`, `WallpaperRenderer.kt` | 측정 상태, 완료 알람·알림 조작, 홈·잠금 배경 적용과 문구 제거 |
| 앱 실행 아이콘 | [매니페스트](../../app/src/main/AndroidManifest.xml) · [적응형 아이콘](../../app/src/main/res/mipmap-anydpi/ic_launcher.xml) | 회색 십자를 배경 레이어(`drawable/ic_launcher_background.xml`)에, 흰 테두리를 두른 검은 체크를 런처의 중앙 안전 영역에 둔다. 십자 두께는 배경 벡터의 `strokeWidth`, 체크 모양은 `res/values/launcher_check_path.xml`에서 수정할 수 있다. 기본 아이콘의 `drawable/ic_launcher_foreground.xml`은 흰색과 검은색 선을 겹쳐 그리고, 테마 아이콘은 같은 경로를 단색으로 그린다. 알림의 작은 아이콘은 `drawable/ic_focus.xml`을 사용한다. |
| 임시 알림 | [temporary 패키지](../../app/src/main/java/com/adastra/focuswallpaper/temporary/) | 접이식 설정, 요일별 현지 시각 계산, 일회성 시스템 알람·알림 |
| 캘린더 | `CalendarUi.kt`, `CalendarMonthView.kt`, `NoteEditorActivity.kt`, `NoteRepository.kt` | 월간 표시 → 날짜 목록 → 편집, 자동 저장, SQLite `notes.db` |
| 노트 | `NotesUi.kt`, `NoteEditorActivity.kt`, `NoteFolderPaths.kt`, `NoteRepository.kt`, `MainActivity.kt` | 최근 메모 검색과 즐겨찾기, 하위 폴더, 메모 일괄 이동, 일반 메모 자동 저장, 화면 복귀 상태 |
| 삭제·복원 | `TrashUi.kt`, `MainActivity.kt`, `NotesUi.kt`, `Store.kt`, `NoteRepository.kt` | 할 일·캘린더·노트 휴지통의 공통 UI, 프리셋과 목록·할 일의 복원, 폴더와 하위 내용의 복원 |
| 백업 | `BackupExporter.kt`, `BackupImporter.kt`, `BackupDatabase.kt` | 두 저장소의 스냅샷, 파일 검사, 교체 실패 시 복구. [기본 SQL 스키마](../../app/src/main/assets/backup-schema-v1.sql) · [형식 2 확장](../../app/src/main/assets/backup-schema-v2-extension.sql) · [형식 3 확장](../../app/src/main/assets/backup-schema-v3-extension.sql) |

## 수정할 때 확인할 경계

- **항목과 목록의 정렬** — 할 일은 항목의 중심이 이웃 행에 들어갈 때 이동한다. 대화에서 요청한 상단 목록·분류의 드래그 정렬은 후속 항목이다. v1.31의 두 화면은 이름을 길게 누른 뒤 같은 화살표 컨트롤을 쓴다.
- **체크리스트의 고정과 루틴** — 완료한 고정 항목은 고정 그룹 안에서 완료순으로 내려가고, 드래그는 같은 그룹의 기준 슬롯을 사용한다. 완료 정렬 값 `completedAt`과 다음 체크 해제일 `routineResetOn`을 따로 기록한다. 날짜 변경 또는 다음 앱 실행 시 기한에 도달한 체크만 풀고 집중과 시간 기록은 보존한다. [루틴 테스트](../../app/src/test/java/com/adastra/focuswallpaper/TaskRoutineTest.kt) · [화면 테스트](../../app/src/test/java/com/adastra/focuswallpaper/ChecklistAndHeaderTest.kt)
- **체크리스트 프리셋** — 목록이 프리셋 ID를 가지며 할 일은 기존 목록 ID로 연결한다. 프리셋 정보가 없는 저장 데이터는 기본 프리셋으로 읽는다. 프리셋 전환 때 마지막 목록을 복원하며, 집중 선택과 측정은 앱 전체에서 유지한다.
- **체크리스트 목록 이동** — 리스트 ID를 보존하고 소속 프리셋만 바꿔 할 일·템플릿·순서·기록을 함께 옮긴다. 이름이 겹치면 번호를 붙인다. 기본 목록을 옮기면 출발 프리셋에 새 빈 목록을 만들고, 보던 목록을 옮기면 출발 프리셋의 기본 목록을 연다. 목록과 프리셋의 기본·마지막 목록 변경은 같은 SharedPreferences 커밋으로 기록한다. [체크리스트 UI 테스트](../../app/src/test/java/com/adastra/focuswallpaper/ChecklistAndHeaderTest.kt)
- **체크리스트 기본 목록 삭제** — 같은 프리셋에 남은 첫 목록을 기본으로 지정한다. 목록이 하나뿐이었다면 새 ID로 ‘할 일’을 만든다. 삭제한 목록의 할 일은 순서, 집중 기록, 휴지통 상태를 보존하고 목록 ID만 바꾼다. 활성 선택, 프리셋의 기본·마지막 목록, 항목과 목록 변경을 같은 SharedPreferences 커밋으로 기록한다. [체크리스트 UI 테스트](../../app/src/test/java/com/adastra/focuswallpaper/ChecklistAndHeaderTest.kt) · [백업 테스트](../../app/src/test/java/com/adastra/focuswallpaper/BackupImporterTest.kt)
- **프리셋 휴지통** — 프리셋의 삭제 시각으로 묶음 전체를 숨기고 자식의 소속과 개별 삭제 상태를 보존한다. 프리셋 복원 시 기존 삭제 상태를 사용한다. 프리셋에 속한 집중을 해제하며, 루틴 체크 해제는 활성 프리셋에 적용하고 복원 후 만료 여부를 다시 확인한다. 영구 삭제와 비우기는 목록·프리셋·할 일을 한 번에 갱신한다. 형식 3은 이전 첫 프리셋이나 목록의 ID가 없어도 가져올 수 있다. [휴지통 UI 테스트](../../app/src/test/java/com/adastra/focuswallpaper/TrashUiTest.kt) · [백업 테스트](../../app/src/test/java/com/adastra/focuswallpaper/BackupImporterTest.kt)
- **시작과 복귀** — 시작 선택의 초기값은 체크리스트 ‘이전 선택’, 캘린더 ‘맨 왼쪽’, 노트 ‘최근 메모’다. 캘린더에서 ‘기본’은 미분류, ‘맨 왼쪽’은 모두다. 숨기거나 삭제한 선택은 보이는 첫 항목으로 대체한다. 노트에서 ‘폴더’를 고르면 최상위에서 시작한다. 같은 실행 중 탭을 오가면 보던 위치를 유지한다.
- **임시 알림** — 전체 스위치와 알림의 활성 여부, 선택한 요일을 확인하고 가장 가까운 시각으로 시스템 알람 하나를 예약한다. 동시에 울리는 알림은 각 ID로 통지한다. 늦게 전달되면 해당 요일의 시간 범위 안에서 놓친 알림마다 최대 한 번 보내고, 실제 전달 시각 이후를 예약한다. 재부팅·앱 업데이트·기기 시각이나 시간대 변경 시 다시 예약한다. 소리·진동 조합은 별도 Android 채널을 쓰며 기기의 알림 채널과 방해금지 설정이 우선한다.
- **임시 알림 설정 이전** — `temporary_reminders`의 v1.39 `day_*`에 저장된 요일만 각각 알림 하나로 변환한다. 이름·시간·모드·소리·진동·개별 활성 여부를 보존하고, 기존 전체 스위치는 그대로 읽는다. 새 `alarms` 배열 작성과 이전 키 제거는 한 번에 적용한다. [이전 및 알림 테스트](../../app/src/test/java/com/adastra/focuswallpaper/temporary/TemporaryRemindersTest.kt)
- **임시 알림 자동 닫기** — 알림별 `autoDismiss`가 켜져 있을 때 Android `Notification.Builder.setTimeoutAfter(60000)`을 사용한다. 키가 없는 이전 설정은 꺼짐으로 읽는다. 종료 시각은 알림을 보내는 범위를 결정하고, 자동 닫기 시간은 각 알림의 게시 시각부터 계산한다.
- **임시 알림 제거** — `temporary/`의 소스와 테스트, `MainActivity`의 설정 표시·화면 상태·예약 호출, 매니페스트의 `TemporaryReminderReceiver`와 진동 권한을 제거하면 된다. 기존 설치에서 정리하려면 이 기능의 예약·알림과 `temporary_reminders_*` 채널, 별도 `temporary_reminders` 환경설정을 대상으로 한다. 백업 DB와 기존 집중 타이머의 저장 구조는 건드릴 필요가 없다. [알림 테스트](../../app/src/test/java/com/adastra/focuswallpaper/temporary/)
- **노트 폴더와 휴지통** — 폴더 ID와 상위 폴더 ID로 계층을 유지한다. 폴더를 휴지통으로 보내면 하위 내용은 숨기고 각각의 소속과 삭제 상태를 보존한다. 폴더 복원 시 이전에 삭제한 내용은 휴지통에서 따로 복원한다. 노트 휴지통 영구 삭제는 할 일과 캘린더에 영향을 주지 않는다.
- **노트 이동** — 폴더 이동은 하위 폴더의 상대 구조와 휴지통 상태를 보존한다. 이름이 겹치면 번호를 붙이고, 현재 위치·자기 자신·하위 폴더는 이동 대상에서 제외한다. 여러 메모의 이동은 한 트랜잭션 안에서 소속만 바꾼다. [저장소 테스트](../../app/src/test/java/com/adastra/focuswallpaper/NoteRepositoryTest.kt)
- **최근 메모 검색** — `NotesUi`는 `NoteRepository.ordinaryNotes()`로 읽은 활성 일반 메모의 제목·본문을 검색한다. 검색 결과의 즐겨찾기·최근 수정 순서와 선택 범위를 유지한다. `MainActivity`는 화면 재생성 시 검색어를 복원한다. [화면 테스트](../../app/src/test/java/com/adastra/focuswallpaper/NotesUiTest.kt)
- **화면 크기와 터치** — 체크리스트와 달력의 분류 줄, 추가 버튼과 내용 시작 위치를 함께 비교한다. 큰 글자, 긴 분류명, 키보드를 연 상태에서 버튼과 입력란이 잘리는지 확인한다.
- **기기에서 확인할 부분** — 잠금·절전·재부팅 뒤의 시간과 알림, 배경 적용·해제, 실제 손가락으로 하는 스크롤과 드래그는 실기기 확인 대상으로 기록한다. 정확한 알람 권한이 없으면 완료 알림이 늦어질 수 있다.
- **기기 간 데이터 이동** — 백업 DB는 사용자가 선택한 시점의 파일이다. 개인 DB나 서명 키는 저장소에 올리지 않는다.

## 빌드와 검증

JDK 17, Android SDK Platform 35와 Build Tools 35.0.0을 준비하고 Android Studio에서 프로젝트를 열거나 SDK 위치를 지정한다. 저장소 루트에서 실행한다.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

Windows에서는 `gradlew.bat testDebugUnitTest lintDebug assembleDebug`를 사용한다. APK는 `app/build/outputs/apk/debug/app-debug.apk`에 생성된다.

[Android Debug APK](../../.github/workflows/android-debug.yml)는 PR, main 푸시, 수동 실행에서 같은 검사를 수행한다. CI는 APK와 검증 보고서를 산출물로 올린다. 기존 설치본의 업데이트를 확인할 때는 제공할 APK와 기존 APK의 서명 인증서를 `apksigner verify --print-certs`로 비교한다. 버전별 CI, 서명 비교, 남은 실기기 확인은 [변경 기록](../REQUESTS_AND_CHANGELOG.md)에 남긴다. [기존 공개 APK 워크플로](../../.github/workflows/publish-apk.yml)는 v1.13 산출물 전용이다.
