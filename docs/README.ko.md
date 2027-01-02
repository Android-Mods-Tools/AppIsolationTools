# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · 한국어 · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

**부트로더를 잠근 상태로 사용하는 임시 root(Locked Bootloader / 미 BLU) 전용** Android 관리 앱입니다. 앱별로 실행 환경 격리를 설정하고, 엔진의 동작 상태와 대상 프로세스의 마운트 상태를 확인할 수 있습니다.

## 다운로드 방법

[GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)에서 릴리스 APK를 다운로드하거나 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager)에서 **App Isolation Tools**를 선택하세요.

릴리스 APK에는 [엔진 커밋 `6f0d4e9`](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd)에서 빌드한 다음 두 구성 요소가 포함되어 있습니다. 직접 빌드하지 않고도 관리 앱에서 배포 및 업데이트할 수 있습니다.

- 커스텀 OnyxZygisk v1.09 엔진(`v1.09-isolation.1`)
- Zygisk Next용 컴패니언 모듈 `app_isolation_zn`(v1.1.0, 내장 버전 표시: `1.1.0-6f0d4e9`)

## 지원 환경 및 제약 사항

- Android 15 / 16 / 17(API 35 이상), ARM64. Android 16을 실행하는 arrows M08도 지원 대상입니다.
- Zygisk Next 또는 OnyxZygisk v1.09가 필요합니다. 둘 다 활성화된 경우 OnyxZygisk가 우선 적용됩니다.
- 기기의 기본 사용자(사용자 0)에 속한 앱을 관리 대상으로 합니다.

**부트로더가 잠금 해제된 기기(BLU)는 지원 대상이 아닙니다.** 하드웨어 기반 [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation)을 통해 검증 측은 `RootOfTrust`의 `deviceLocked`와 `verifiedBootState` 필드로 부트로더 잠금 해제 상태를 판별할 수 있습니다. 마운트나 모듈을 격리해도 이 증명 결과는 바뀌지 않습니다.

부트로더가 잠긴 기기에서도 모든 root 흔적이 완전히 사라지거나 특정 앱의 무결성 검사를 반드시 통과한다는 보장은 없습니다.

## 격리 동작 방식

- **마운트 격리.** 두 백엔드 모두에서 `StrictClean`은 Hybrid Mount가 생성한 `/system/lib64` 및 `/vendor/lib64`의 OverlayFS 마운트와 `/adb/*` 아래에서 root 관련으로 식별된 마운트를 대상으로 처리합니다. `parent_id`로 마운트의 부모-자식 관계를 추적하여 자식 마운트부터 부모 마운트 순으로 마운트 해제하며, 최대 3패스까지 처리한 뒤 다시 스캔하여 남은 대상이 없는지 확인합니다.
- **모듈 로드 제어.** 커스텀 OnyxZygisk 엔진은 선택한 앱의 일반 프로세스와 격리 프로세스 모두에서 Classic 및 FN 모듈의 로드를 건너뜁니다. Zygisk Next에서는 컴패니언 모듈이 마운트를 격리합니다.
- **선택적 경로 보호.** 호환되는 TempRoot 환경에서는 LKM 기반 SUSFS와 연동하여 도구 자체의 경로를 숨길 수 있습니다.

대상 APK와 앱 자체의 검사 로직은 수정하지 않습니다. 대상 앱의 Java·JNI·네이티브 함수를 후킹하거나 검사 결과를 변조하지도 않습니다. 관리 앱에는 네트워크 권한(`INTERNET`)이나 상주 백그라운드 서비스가 없습니다.

## 백엔드별 차이점

| 백엔드 | 격리 방식 | 적용 범위 및 주의 사항 |
| --- | --- | --- |
| 커스텀 OnyxZygisk v1.09 | 엔진이 모듈 로드와 `StrictClean`을 제어합니다. | 선택한 앱의 일반 프로세스와 격리 프로세스에 적용됩니다. 다른 앱의 설정은 변경하지 않습니다. |
| Zygisk Next(원본) + 컴패니언 | `app_isolation_zn`이 `policy.v1`에 따라 `StrictClean`을 실행합니다. | 선택한 앱에 적용됩니다. 다른 Zygisk 모듈의 로드 여부는 각 모듈의 설정에도 좌우됩니다. |
| Zygisk Next(원본) + KernelSU 연동 | DenyList 강제 적용과 KernelSU 마운트 격리는 적용 범위가 다릅니다. | KernelSU에서 **모듈 마운트 해제**가 활성화된 모든 비 root 앱에 적용됩니다. 선택하지 않은 앱에서도 GPU 드라이버나 오디오 모듈에 접근하지 못할 수 있습니다. |

**KernelSU 마운트 격리 연동은 관리 앱에서 상태 표시 전용(읽기 전용)입니다.** 관리 앱에서 마운트를 직접 등록하거나 해제하지 않습니다. **진단** 탭에서는 Zygisk Next의 `memory_type`, `linker`, DenyList 설정과 이번 부팅 중 KernelSU에 동기화된 건수를 확인할 수 있습니다. 이 건수는 마운트 등록 기록일 뿐이며, 특정 앱의 격리 결과나 어떤 모듈이 로드되었는지는 판별할 수 없습니다.

동일한 기기·앱·모듈 구성에서 시작 시간이나 메모리 사용량을 비교한 벤치마크는 없습니다. 위 표는 적용 범위의 차이를 설명하는 것이며, 상대적인 성능이나 차단율을 보장하지 않습니다.

## 초기 설정

관리 앱을 열고 root 권한을 허용한 뒤 **진단** 탭에서 감지된 백엔드와 버전을 확인하세요.

root 권한을 확인할 수 없는 경우 원시 `su` 오류 대신 **root 권한을 사용할 수 없음**이 표시됩니다. KernelSU 등의 root 관리자에서 App Isolation Tools에 슈퍼유저 권한을 허용한 뒤 **다시 확인**을 탭하세요.

### Zygisk Next

Zygisk Next 본체는 별도로 설치해야 합니다. **앱** 탭의 **시스템 엔진**에서 **내장 모듈 설치**를 선택하세요. 설치 후 작업을 저장하고 화면 상단의 **지금 재부팅**을 탭하여 기기 재부팅을 확인합니다.

DenyList 강제 적용이 켜져 있으면 목록에 포함된 앱에서 컴패니언 모듈이 로드되지 않습니다. 충돌 경고가 표시되면 경고 카드에서 **마운트 해제 전용(just_umount)으로 전환**을 선택할 수 있습니다. **이 변경 사항은 전체 DenyList에 적용됩니다.**

### OnyxZygisk v1.09

**엔진 업데이트 스테이징**을 선택하여 현재 파일을 백업하고 호환 버전을 스테이징합니다. 작업을 저장한 뒤 **엔진 활성화 · 소프트 재시작**을 선택하고 확인합니다. 데몬과 Android 프레임워크를 함께 다시 불러오므로 실행 중인 앱은 종료됩니다.

직접 플래싱한 엔진이라도 모듈 측과 런타임 측 파일의 SHA-256 해시가 내장 사본과 일치하면 스테이징된 상태로 인식합니다. 다만 직접 설치한 경우에는 관리 앱에 복원용 백업이 생성되지 않습니다.

## 대상 앱 선택

1. **대상 앱 선택**을 탭해 전체 화면 앱 선택기를 엽니다. 앱 이름 또는 패키지 이름으로 검색하고 **사용자 앱**, **격리됨**, **전체**로 필터링할 수 있습니다. **전체**에는 Android가 관리 앱에 조회를 허용한 대상 후보가 표시됩니다.
2. 앱 항목을 탭하면 관리 화면으로 돌아옵니다. 앱을 선택하는 것만으로는 설정이 변경되지 않습니다.
3. **다음 실행부터 격리**를 켜거나 끄고 **이 앱에 적용**으로 확정합니다. 대상 앱만 종료되며 다음에 다시 열면 변경 사항이 적용됩니다. 소프트 재시작이나 기기 재부팅은 필요하지 않습니다.
4. **격리된 앱** 목록의 항목을 탭하면 설정을 바꾸지 않고 표시 중인 앱만 전환할 수 있습니다.

**격리됨**은 격리 규칙이 저장되어 있음을 의미합니다. **진단** 탭에서 엔진 로드 상태, 대상 프로세스, 시스템 OverlayFS 마운트 수를 확인할 수 있습니다. 실제 동작은 대상 앱을 직접 열어 확인하세요.

## TempRoot의 LKM 기반 SUSFS 연동

### 자동 감지

`susfs_guard_lkm`이 실행 중(`live`)이고 KernelSU가 SUSFS 지원(`Supported`) 및 `SUSFS_LKM_MODULES` 기능을 보고한 경우에만 **앱** 및 **진단** 탭에 SUSFS 카드가 표시됩니다. 심볼릭 링크로 된 `ksud`는 링크를 따라간 실제 대상이 `/data/adb` 하위의 실행 가능한 일반 파일인 경우에만 사용합니다.

카드에는 버전, 주요 활성 기능, 실존하는 도구 관련 경로의 전체 개수와 등록된 개수가 표시됩니다. 개수를 가져올 수 없으면 **알 수 없음**으로 표시됩니다. 등록 개수만으로는 경로를 등록한 주체나 개별 앱에서 보이는 상태를 판별할 수 없습니다.

**진단** 탭의 카드는 읽기 전용입니다. 공식 KernelSU의 커널 소스 패치 방식은 지원되지 않습니다. SUSFS가 없는 기기에서는 카드가 표시되지 않으며 기존 화면을 그대로 사용할 수 있습니다.

### 도구 자체 경로 보호(선택 사항)

`CONFIG_KSU_SUSFS_SUS_PATH`가 활성화되어 있고 `/proc/susfs_path`를 읽고 쓸 수 있는 경우 **앱** 탭에 **도구 경로 보호**가 표시됩니다.

- **켜고** 확인하면 아래 표의 경로 중 실제로 존재하면서 아직 등록되지 않은 경로(최대 4개)를 `/proc/susfs_path`에 개별 등록합니다.
- **끄면** 부팅 ID와 추가 기록을 바탕으로 이번 부팅 중 이 앱이 추가한 경로만 제거합니다. 수동으로 등록했거나 다른 모듈이 등록한 기존 경로는 유지됩니다.
- **재동기화.** 보호를 켠 채 기기를 재부팅한 뒤 등 관리 앱을 열었을 때 누락된 등록이 있으면 세션당 최대 1회 자동으로 재동기화를 시도합니다. 누락된 항목이 있을 때 **지금 동기화**를 직접 탭할 수도 있습니다.

### 디렉터리 권한 자동 복구

경로 작업을 수행하기 전에 각 경로의 권한을 확인하며, 작업이 실패한 경우를 포함해 완료 후 원래의 안전한 권한으로 되돌립니다. 활성화·비활성화·동기화 작업이 끝날 때도 대상 디렉터리를 다시 점검합니다. `0777`처럼 그룹 또는 기타 사용자에게 쓰기 권한이 허용된 경우에는 다음 기본값으로 복구합니다.

| 대상 디렉터리 | 복구 기본값 |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## 업데이트 및 복원

관리 앱을 열거나 상태를 다시 확인할 때 설치된 버전이 내장 버전과 다르고 업데이트 가능한 조건이라면 자동으로 업데이트를 준비합니다. OnyxZygisk는 관리 앱을 통해 이전에 배포한 이력이 있어야 하며, Zygisk Next는 컴패니언 모듈이 이미 설치되어 있고 적용 대기 중인 업데이트 파일이 없어야 합니다.

자동 업데이트 시도는 백엔드당 세션별 최대 1회로 제한됩니다. 완료되면 Snackbar로 알림을 표시하며, 적용에 필요한 작업 버튼은 **앱** 탭 상단 카드에 유지됩니다. **업데이트가 자동으로 기기를 재부팅하거나 소프트 재시작을 실행하지는 않습니다.** 소프트 재시작이나 기기 재부팅은 확인 대화상자에서 사용자가 직접 승인한 경우에만 실행됩니다.

- **개별 앱 격리 해제**는 해당 앱의 격리 스위치를 끄고 확정하면 됩니다. 이미 제거된 앱은 **격리된 앱** 목록에서 선택한 뒤 **이 등록 제거**를 사용하세요.
- **격리 정책 파일이 손상된 경우**에는 **격리 정책 복원**을 선택합니다. 손상된 원본을 백업하고 유효하며 충돌이 없는 규칙만 남깁니다. 복구할 수 있는 규칙이 없으면 정책이 비워집니다.
- **Zygisk Next**의 **모듈 제거**는 격리 설정을 유지한 채 컴패니언 모듈과 적용 대기 중인 업데이트 파일을 삭제합니다. 실행 중인 컴패니언은 기기를 재부팅한 후 중지됩니다.
- **OnyxZygisk**의 **이전 엔진 복원**은 모든 앱 격리 규칙을 유지한 채 백업된 엔진 파일을 복원합니다. 업데이트가 중단된 경우에는 먼저 이 복원 작업을 진행한 뒤 다시 업데이트를 준비할 수 있습니다. 복원된 버전은 시스템 엔진을 다시 불러올 때 적용됩니다.

## 지원 언어

다음 10개 언어를 지원합니다.

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Android 13 이상의 OS 앱별 언어 설정(`locales_config.xml`)을 지원하므로 기기의 시스템 설정에서 앱 단위로 표시 언어를 변경할 수 있습니다.

## 공개 소스 코드 및 라이선스

[관리 앱](https://github.com/Android-Mods-Tools/AppIsolationTools)과 [호환 엔진](https://github.com/Android-Mods-Tools/app-isolation-engine)은 [AGPL-3.0](../LICENSE) 라이선스로 공개되어 있습니다. 개발자는 ryuya0124입니다. **정보** → **오픈소스 라이선스**에서 업스트림 OnyxZygisk 및 의존 라이브러리의 라이선스와 고지 사항을 확인할 수 있습니다.

[개발자 문서](DEVELOPMENT.md) · [빌드 환경](build-environment.md) · [배포 절차](releasing.md)

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
