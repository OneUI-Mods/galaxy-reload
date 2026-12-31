# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [**한국어**](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Reload는 화면이 켜져 있고 잠금이 해제된 상태에서 SystemUI만 다시 로드합니다. 앱에 내장된 Vector 훅이 인증 정보나 잠금 설정을 변경하지 않고 잠금 해제 상태를 그대로 이어받습니다.

## 지원 환경

- Android 16(API 36) 이상이 설치된 루팅된 Galaxy 기기(`arm64-v8a`, `minSdk = 36`, `targetSdk = 37`). Android 소유자 계정에서 사용하세요.
- 필요한 클래스, 메서드, 필드의 구조 검사를 통과하는 SystemUI.
- libxposed API 102를 지원하는 Vector.

OS 업데이트 이후에는 DexKit과 런타임 검증으로 잠금 해제 인계에 필요한 잠금 화면 코드를 동적으로 식별하며, SystemUI 호환성 검사 결과를 캐시합니다.

## 설치 및 사용 방법

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 또는 [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases)에서 서명된 릴리스 APK를 설치합니다. 업데이트 시 동일 서명의 APK를 덮어씌워 설치합니다.
2. Vector에서 Galaxy Reload를 활성화하고 적용 대상에 SystemUI를 추가합니다.
3. 화면을 켜고 잠금을 해제한 뒤, Galaxy Reload의 **다시 로드** 탭에서 **루트 권한 확인**을 탭하고 루트 관리 앱에서 권한을 허용합니다.
4. 호환성 상태를 확인한 뒤 **SystemUI 다시 로드**를 탭합니다.

일반 다시 로드 중에는 기기가 잠겨 있거나, 화면이 꺼져 있거나, 강력 인증이 필요한 경우 잠금 해제 인계를 거부합니다. 작업 중 이러한 상태로 바뀌어도 인계가 중단되며, 실패한 경우 수동으로 잠금을 해제해 주세요.

## SystemUI 충돌 보호

`xposed-runtime-kit` 기반의 공통 충돌 보호는 SystemUI 충돌 및 포그라운드 응답 없음(ANR)을 **120초 이내 총 3회** 감지하면 훅을 자동으로 중지합니다. Galaxy Reload가 의도적으로 실행한 다시 로드는 집계하지 않습니다. 또한 ART 메서드 인라이닝으로 인한 후킹 누락을 방지하기 위해 공용 `InlineDeoptimizer`를 사용합니다.

**다시 로드** 탭의 **보호 상태 확인**에서 중지 여부를 확인할 수 있으며, 재개하려면 **보호 상태 초기화**를 탭한 뒤 SystemUI를 다시 로드하세요. 모듈, SystemUI, OS 중 하나를 업데이트해도 다음 SystemUI 시작 시 자동으로 해제됩니다.

## 명령줄에서 사용

**명령어** 탭에서 **명령어 준비**를 탭하면 `/data/local/tmp/galaxy-reload`가 생성됩니다. 설치된 APK를 참조하므로 같은 서명으로 업데이트한 후에도 그대로 사용할 수 있습니다.

ADB에서 루트 권한으로 상태를 확인하는 예시입니다. 다른 작업을 실행하려면 마지막의 `check`를 아래 표의 명령으로 바꾸세요.

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| 명령 | 동작 |
| --- | --- |
| `check` | SystemUI를 다시 로드하지 않고 일반 다시 로드 가능 여부만 확인합니다. |
| `reload` | 앱과 동일한 사전 검사를 수행하고 잠금 해제 상태를 유지한 채 SystemUI를 다시 로드합니다. |
| `reload-locked` | 잠금 해제 요청을 생성하지 않고 잠금 화면을 유지한 채 SystemUI를 다시 로드합니다. |
| `guard-status` | 현재 SystemUI 프로세스에서 감시와 훅이 정상 동작 중일 때만 `GUARD_OK`를 반환합니다. |
| `reset-guard` | 충돌 기록과 자동 중지를 해제합니다. 실행 중인 감시는 유지되며 중지된 훅은 SystemUI 다시 로드 시 재개됩니다. |

`check`의 `SETUP`은 APK 구조만 확인된 상태입니다. `reload`가 10초 이내에 완료되지 않았을 때 `RELOAD_TIMEOUT`은 새 SystemUI 프로세스 시작을 확인하지 못했음을, `UNLOCK_NEEDED`는 시작은 확인되었으나 잠금 해제 인계가 완료되지 않았음을 의미합니다(이 경우 수동으로 잠금을 해제해 주세요).

`reload-locked`는 Android 소유자가 부팅 후 최초 인증을 마친 상태에서 화면이 켜져 있고 잠금 상태일 때만 사용할 수 있습니다. 작업이 거부되면 표시된 사유를 확인하고 조건을 충족한 뒤 다시 실행하세요.

## 외관 및 라이선스 화면

Material 3 라이트/다크 테마를 지원합니다. **정보** 탭의 **Material You**에서 배경화면 연동 동적 색상을 켜거나 끌 수 있으며, 끄거나 미지원 기기에서는 기본 블루 테마를 사용합니다.

**정보** 탭의 **오픈소스 라이선스**에서 통합 전체 화면 UI로 라이브러리명·라이선스명을 검색하고 상세 화면에서 본문을 복사할 수 있습니다.

## 지원 언어

다음 10개 언어를 지원합니다.

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Android 13 이상 기기에서는 OS의 **설정 → 애플리케이션 → 앱 언어**에서 이 앱의 표시 언어를 개별적으로 지정할 수 있습니다(`android:localeConfig` 지원).

## APK 크기 및 메모리 사용량

훅은 메인 SystemUI 프로세스에만 상주하며 스크린샷 처리 등 보조 프로세스에서는 즉시 분리됩니다.

릴리스 APK는 R8로 DEX와 리소스를 축소하고, 네이티브 라이브러리는 `arm64-v8a`, 언어 리소스는 지원 10개 로케일로 한정하여 APK 크기와 SystemUI 프로세스 내 상주 DEX 메모리 사용량을 줄였습니다.

## 문자열 호환성

라이선스 검색과 버전 표시에서 특수 공백 문자의 기존 호환 처리 방식을 유지합니다.

## 개발자 정보 및 라이선스

- 빌드 절차, 내부 구조 및 검증 방법은 [개발자 가이드(일본어)](development.md)와 [빌드 환경](build-environment.md)을 참고하세요.
- 버그는 기기 모델명, OS 및 대상 앱 버전, 재현 절차와 함께 [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues)로 제보해 주세요.
- 앱 본체 라이선스는 [LICENSE](../LICENSE), 의존성 라이선스는 앱 내 또는 동봉된 제3자 고지를 참고하세요.

Galaxy Reload는 Samsung 공식 앱이 아닙니다.

[OneUI Mods 앱 목록](https://github.com/OneUI-Mods)

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
