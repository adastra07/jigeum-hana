# 지금 하나 백업 DB

설정 → 백업 → 파일로 내보내기에서 생성하는 독립 SQLite 3 파일이다. 베이스노트 호환 DB가 아니며 앱 내부 저장소의 파일 복사도 아니다. 현재 모델을 읽어 정규화된 전용 DB를 만든다. SQLite 도구나 AI로 구조를 읽어 별도 데이터 변환 작업을 할 수 있도록 열과 단위를 명시한다.

## 식별과 호환성

- 기본 파일명: `jigeum-hana-backup-yyyyMMdd-HHmmss.db` (기기 현지 시각).
- 현재 내보내기는 형식 3이다. `PRAGMA application_id = 0x4a484e41`, `PRAGMA user_version = 3`.
- `backup_info`에는 `format=jigeum-hana`, `user_version`과 같은 `schema_version`, 생성 앱 버전, 생성 시각을 기록한다.
- 앞으로 구조가 바뀌면 형식 버전을 올리고 이전 버전의 빠진 값은 명시한 기본값으로 해석한다. 새 기능에 필요한 열·테이블은 그때 추가한다.
- 형식 3 파일을 생성할 때 빈 기본 스키마에 형식 2와 형식 3 확장을 순서대로 적용한다. [기본 스키마](../app/src/main/assets/backup-schema-v1.sql) · [형식 2 확장](../app/src/main/assets/backup-schema-v2-extension.sql) · [형식 3 확장](../app/src/main/assets/backup-schema-v3-extension.sql)

## 테이블

| 테이블 | 저장 내용 및 규칙 |
|---|---|
| `backup_info` | `id=1` 한 행. `format`, `schema_version`, `app_version`, `created_at_epoch_ms` |
| `task_categories` | 목록 `id`, `name`, `position`, `template_text`, `preset_id`. 목록 순서대로 position=0부터. |
| `checklist_presets` (형식 2 선택, 형식 3 필수) | 체크리스트 프리셋 `id`, `title`, `position`, `default_category_id`, `last_category_id`. 형식 3부터 `deleted_at_epoch_ms`를 기록한다. |
| `tasks` | `id`, `title`, `category_id`, `position`, `completed`, `focus_mode`, `focus_minutes`, `stopwatch_elapsed_ms`, `deleted_at_epoch_ms`, `completed_at_epoch_ms`. 고정·루틴의 선택적 확장 열은 아래 v1.35 항목을 참고한다. |
| `calendar_categories` | `id`, `name`, `color_argb`, `position`. 미분류 ID는 `uncategorized`. 분류 순서 보존 |
| `calendar_entries` | `id`, `title`, `body`, `category_id`, `start_date`, `end_date`, `start_minute`, `end_minute`, `deleted_at_epoch_ms`, `created_at_epoch_ms`, `updated_at_epoch_ms`, `body_format` |
| `note_folders` (형식 2 이상) | 폴더 `id`, `name`, `parent_id`, `deleted_at_epoch_ms`. 최상위 폴더는 `parent_id`가 NULL이다. |
| `ordinary_notes` (형식 2 이상) | `id`, `title`, `body`, `folder_id`, `deleted_at_epoch_ms`, `created_at_epoch_ms`, `updated_at_epoch_ms`, `body_format`, `is_favorite`. 폴더 밖의 메모는 `folder_id`가 NULL이다. |
| `app_settings` | `id=1`. `default_focus_mode`, `font_step`, `last_minutes`, `last_stopwatch`, `wallpaper_enabled`, `wallpaper_color_argb`, `calendar_hide_uncategorized`, `completed_tasks_last`, `checklist_start_mode`, `calendar_start_mode`, `last_calendar_category_id`, `show_calendar_in_notes`·`notes_start_view` (형식 2 이상). 이전 파일의 선택적 열 기본값은 아래 가져오기 항목을 참고한다. |
| `focus_presets` | `position` 0·1·2의 세 행과 각 `minutes`. 저장된 세 프리셋 순서 유지 |
| `focus_state` | `id=1`. `selected_task_id`, `selected_category_id`, `timer_task_id`, `title`, `mode`, `status`, `was_running`, `remaining_ms`, `elapsed_ms` |

## 값 해석

- ID는 문자열이며 동일 파일 안의 연결을 보존한다. 항목 소속은 별도 분류 테이블의 ID를 참조한다.
- `tasks.position`은 활성과 휴지통을 포함한 원본 배열 순서다. 활성 목록은 해당 `category_id`의 삭제 시각 0인 할 일을 `position` 순으로 표시한다. 프리셋을 휴지통에 보내면 해당 프리셋의 할 일은 개별 휴지통 목록에서도 숨긴다. 할 일과 프리셋은 각각 삭제 시각 내림차순으로 표시한다.
- 완료/설정 불리언은 정수 0 또는 1. 삭제 시각은 0이면 활성, 양수이면 휴지통이다. 복원 시 해당 값을 0으로 바꾸는 의미다. 별도 중복 휴지통 테이블은 두지 않는다.
- `focus_mode`: `unassigned`(미지정/0분), `timer`, `stopwatch`. `focus_minutes`는 원래 저장값 0~180을 보존한다. 스탑워치에서는 이 숫자를 카운트다운으로 사용하지 않는다.
- `stopwatch_elapsed_ms`는 항목별 누적 밀리초다. 현재 실행 중인 스탑워치 항목도 백업 시점까지 계산하여 기록한다.
- 날짜는 ISO `YYYY-MM-DD`, 기간의 양 끝 날짜를 모두 포함한다. 시작/종료 분은 현지 시각의 자정 이후 0~1439분이며 둘 다 NULL이면 종일이다. 여러 날 일정은 시작일의 start_minute에서 종료일의 end_minute까지다.
- `_epoch_ms`는 UTC Unix epoch 밀리초. 백업 파일명 현지 시각과 구분한다.
- `color_argb`는 Android의 부호 있는 32비트 ARGB 정수다. 베이스노트의 팔레트 번호와 다르다.
- `font_step`은 0~8, 기본은 4. `default_focus_mode`는 `last`(최근 설정), `unassigned`, `stopwatch`.
- 캘린더 본문은 현재 일반 텍스트이며 `body_format=plain`. 날짜·시간과 자유 제목을 별도 열로 보존한다.
- 일반 메모의 본문도 `body_format=plain`으로 기록한다. 일반 메모와 캘린더 일정의 ID는 두 테이블 전체에서 고유해야 한다.
- `note_folders.parent_id`는 상위 폴더의 ID를 가리킨다. 폴더 관계에 순환은 허용하지 않는다. 같은 상위 폴더 안에서는 휴지통에 보낸 폴더의 이름도 예약한다. 이름 비교에서는 ASCII 대소문자를 구분하지 않는다.
- 폴더를 휴지통에 보내면 그 폴더의 `deleted_at_epoch_ms`에 시각을 기록한다. 함께 숨겨지는 하위 폴더·메모의 기존 삭제 시각과 소속도 파일에 보존한다.
- `ordinary_notes.is_favorite`는 즐겨찾기 여부를 0 또는 1로 기록한다. 노트 탭에서 캘린더를 표시하는 설정은 `app_settings.show_calendar_in_notes`에 0 또는 1로 기록한다. `app_settings.notes_start_view`는 `recent`(최근 메모) 또는 `folders`(폴더)다. 형식 1에서 가져올 때 기본값은 각각 0과 `recent`다.
- 실행 중인 타이머/스탑워치는 **백업 안에서만** `paused`로 기록하고 `was_running=1`로 원래 상태를 남긴다. 만료된 카운트다운은 `finished`다. 원본 실행은 계속된다. `remaining_ms`·`elapsed_ms`는 백업 순간의 값이다. `paused`로 기록한 측정은 복원 후 사용자가 재개할 때까지 백업 시점의 시간을 유지한다. 기기 부팅 번호·elapsedRealtime·과거 종료 시각은 옮기지 않는다.
- UI 선택 ID가 더 이상 존재하지 않으면 task 참조는 NULL, 선택 목록은 기본 목록으로 기록한다.

## 생성 및 검증

시스템 문서 생성 창에서 사용자가 저장 위치·파일명을 선택한다. 추가 저장소 권한은 요청하지 않는다. 선택 완료 시 현재 데이터의 스냅샷을 읽고, 백그라운드에서 앱 임시 공간에 트랜잭션으로 DB를 생성한다. 외래키 제약, 단일 파일 journal_mode=DELETE, 닫은 후 재개방한 quick_check·foreign_key_check를 통과한 파일만 선택한 위치로 복사한다. 성공·실패를 구분해 알리고 임시 DB는 정리한다. 취소 시 앱 데이터와 실행 상태를 바꾸지 않는다.

할 일과 고정·루틴, 목록과 템플릿, 캘린더 분류와 일정, 노트 폴더·메모, 휴지통, 앱 설정, 시간 프리셋, 항목별 경과 시간과 현재 집중 상태를 포함한다. OS 알림/정확한 알람 허용 상태, 실제 시스템 배경 이미지, 배경 적용을 추적하는 기기 내부 상태는 백업 설정에 포함하지 않는다.

노트의 열린 폴더, 다중 선택, 최근 메모 검색어는 화면 상태다. 백업으로 옮기는 노트 설정은 `show_calendar_in_notes`와 `notes_start_view`다.

‘임시’ 알림 목록과 각 알림의 요일·시간·이름·소리·진동·자동 닫기 설정은 기기에 따로 저장한다. 백업 파일을 만들거나 가져올 때 이 설정은 기기에 유지된다.

반복 일정·일정 알림·D-DAY·캘린더의 상단 고정과 즐겨찾기·보관함·비밀번호 잠금·체크리스트 마감일은 백업 범위에서 제외한다. 메모 이미지는 후속 작업이다. 베이스노트 원본 DB와 개인 데이터는 소스·테스트·APK에 포함하지 않는다.

## 가져오기

v1.26에서 내보내기를, v1.27에서 가져오기를 도입했다. v1.27~v1.31은 형식 1, v1.32~v1.36은 형식 1~2, v1.37부터는 형식 1~3을 가져올 수 있다. 파일 검사와 사용자 확인 후 데이터를 교체한다. 형식 1을 가져올 때는 기기에 있는 일반 메모·폴더와 노트 휴지통을 유지한다. 형식 2와 3을 가져올 때는 이 데이터도 파일 내용으로 교체한다. 파일 선택이나 교체를 취소하면 기존 데이터를 유지한다. BaseNote DB를 옮기려면 먼저 이 명세에 맞춰 변환해야 한다.

### v1.30 선택적 표시 설정

형식 1의 `app_settings`에는 선택적 확장 열 `calendar_hide_uncategorized`(정수 0/1, 기본 0)를 추가한다. 기존 필수 열·ID·버전과 연결은 바꾸지 않는다. 새 앱은 이 열이 없는 이전 백업을 0(미분류 탭 표시)으로 읽는다. 이전 앱은 추가 열을 무시하여 기존 데이터를 그대로 읽을 수 있다. 새로 내보낸 백업에는 숨김 설정도 저장된다.

완료 항목 표시 설정 `app_settings.completed_tasks_last`(0/1, 기본 1), 완료 순서용 `tasks.completed_at_epoch_ms`(0 이상 정수, 기본 0)도 선택적 확장 열이다. 저장된 tasks.position은 체크 해제 시 복귀할 기준 순서이며, 완료 순서는 추가 열로 분리한다. 이전 백업에서 없는 열은 각각 1과 0으로 읽는다.

### v1.31 시작 선택 설정

선택적 열은 다음과 같다. `app_settings.checklist_start_mode`(default/first/last, 기본 last), `calendar_start_mode`(같은 값, 기본 first), `last_calendar_category_id`(기본 빈 문자열=모두). 기존 백업에서 누락되면 위 기본값을 사용한다.

### v1.35 체크리스트 선택적 확장

형식 2에 아래 열을 더한다. 이전 형식 1·2에 열이 없으면 템플릿은 빈 문자열, 고정은 꺼짐, 루틴과 다음 해제일은 NULL로 읽는다. 기존 형식 2를 지원하는 v1.32~v1.34의 가져오기는 기존 열을 읽는다.

| 열 | 값 |
|---|---|
| `task_categories.template_text` | 새 할 일 제목에 넣을 문자열. 빈 값은 템플릿 없음. |
| `tasks.is_pinned` | 0 또는 1. 기준 순서는 `position`으로 보존한다. |
| `tasks.routine_period` | `interval`, `monthly`, `weekly` 또는 루틴 미설정인 경우 NULL. |
| `tasks.routine_value` | 일 간격 1~9,999, 매월 1~31일, 또는 요일 비트 마스크 1~127. 월요일은 1(첫 비트), 일요일은 64(일곱째 비트)다. |
| `tasks.routine_starts_on` | 루틴 설정일 `YYYY-MM-DD`. 일 간격의 기준 날짜다. |
| `tasks.routine_skip_short_months` | 매월 해당 날짜가 없는 달을 1이면 건너뛰고 0이면 말일에 적용한다. |
| `tasks.routine_reset_on` | 완료 체크를 풀 다음 현지 날짜 `YYYY-MM-DD`. 앱에서 해당 날짜에 도달한 체크를 해제한다. |

### v1.36 체크리스트 프리셋 확장

`task_categories.preset_id`는 `checklist_presets.id`와 연결된다. 프리셋 기본 목록과 마지막 목록은 각각 `default_category_id`, `last_category_id`로 보존하며 둘 다 해당 프리셋에 속한다. 앱에서 활성 프리셋을 고르는 기준은 `focus_state.selected_category_id`가 속한 프리셋이다. 프리셋의 순환 순서는 `checklist_presets.position`으로 보존한다.

이 확장 없이 저장한 이전 형식 1·2의 목록과 할 일은 첫 프리셋 `default`에 들어간다. 그 프리셋은 제목 ‘체크리스트’, 기본 목록 ID `default`, 마지막 목록은 기존 `selected_category_id`를 사용한다. 기존 형식 2를 지원하는 구버전은 목록과 할 일의 기존 열을 가져온다.

### v1.37 프리셋 휴지통과 목록 이동

형식 3은 `checklist_presets.deleted_at_epoch_ms`에 프리셋 삭제 시각을 정수로 기록한다. 0은 활성, 양수는 휴지통이다. 함께 숨겨진 목록과 할 일의 소속, 할 일을 따로 삭제한 시각, 항목 순서는 그대로 저장한다. 형식 1·2의 프리셋 삭제 시각은 0으로 읽는다.

형식 3에는 활성 프리셋이 하나 이상 있어야 하며 `focus_state.selected_category_id`는 활성 프리셋의 목록을 가리킨다. 처음 생성된 프리셋이 영구 삭제되거나 기본 목록이 다른 프리셋으로 이동할 수 있으므로 기본 목록은 각 프리셋의 `default_category_id`로 결정한다.

v1.38에서 기본 목록을 삭제하면 형식 3의 기존 열에 새 기본 목록 ID와 재배정된 할 일의 목록 ID를 저장한다. 형식 1·2 가져오기 호환은 유지한다.
