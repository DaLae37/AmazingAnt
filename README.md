# AmazingAnt

Apache Ant 기반 Java 프로젝트를 Gradle로 일괄 전환하고 빌드 결과물을 비교하는 Java Swing 프로그램

## 실행 방법

Windows · Linux · macOS에서 JDK 8, 21, 25로 실행함. 원본과 분리된 임시 디렉터리에서 오프라인으로 빌드함

| 구분 | 실행 명령어 | 빌드 도구 |
|---|---|---|
| 비내장판 | `java -jar AmazingAnt.jar` | Ant와 Gradle 설치 경로를 각각 지정 |
| 내장판 | `java -jar AmazingAnt-full.jar` | 빌드용 JDK에 맞춰 내장 Ant와 Gradle을 자동 선택 |

## 사용 방법

1. **설정**에서 JDK 설치 경로를 지정함. Ant Target을 비워 두면 프로젝트별 기본 Target을 사용함
2. **폴더 선택**에서 프로젝트 또는 상위 디렉터리를 선택하면 `build.xml`과 컴파일 대상 Java 소스의 인코딩을 분석함
3. 필요 시 **소스 인코딩** 열의 **변경**을 눌러 프로젝트별로 UTF-8, MS949(CP949), EUC-KR 중 하나를 지정함. 기본은 Ant 설정을 사용하며 미지정 시 UTF-8을 사용함
4. 대상 프로젝트를 체크하고 **검증 방식**에 따라 변환함

| 검증 방식 | 처리 내용 |
|---|---|
| Ant와 Gradle 빌드 후 비교 | **변환 및 검증**을 누르면 각각 빌드해 JAR을 비교함 |
| 검증 안 함 | **변환만 실행**을 누르면 빌드와 JAR 비교를 생략함 |

변환할 소스가 있으면 파일별 인코딩을 확인하고 **인코딩 변환 허용**을 누름. 검증 시 임시 사본만 변환하며 인코딩을 판별할 수 없거나 문자 손실이 발생하면 적용을 보류함

기본 검증은 JAR 내부 콘텐츠와 확인 가능한 컴파일 클래스패스를 비교함. JAR에 포함된 `.java` 파일은 승인한 인코딩 변환만 **소스 인코딩 차이**로 구분함. 공백, 줄바꿈 등 내용이 달라지면 **소스 불일치**로 처리함

**설정 → 엄격 검증**은 JAR 전체의 SHA-256까지 일치해야 함. **두 JAR 비교**에서는 UTF-8, MS949(EUC-KR 호환)로 인코딩을 추정함

## 결과 확인 및 적용

프로젝트를 더블클릭하면 분석 결과와 빌드 로그, 불일치 파일을 확인할 수 있음. **보고서 저장**에서 CSV 또는 JSON으로 저장함

**프로젝트 적용**에서 백업 경로와 변환할 소스, 삭제할 Ant 설정을 확인한 후 **백업 후 전환**을 누름. 검증을 생략한 경우 **검증 없이 백업 후 전환**을 누름

- 기존 폴더명에 `_ant`를 붙여 같은 상위 폴더에 백업함. 이미 있으면 `_ant_1`, `_ant_2` 순으로 생성함
- 백업 후 현재 폴더의 컴파일 대상 Java 소스를 지정한 인코딩으로 변환함. 백업한 소스는 원본 인코딩을 유지함
- 현재 폴더에서 `build.xml`과 확인된 Ant 전용 설정을 지우고 `build.gradle`과 `settings.gradle`을 생성함. 기존 JAR과 공용 리소스는 유지함

형상관리 정보와 `.gradle` 캐시는 현재 폴더에만 유지함. 상위 폴더를 다시 분석할 때 백업은 제외함

기존 Gradle 설정이 있거나 분석 후 원본이 변경되면 적용을 보류함. 전환 도중 실패하거나 취소하면 해당 프로젝트의 소스와 Ant 설정을 복구하고 완료된 백업은 유지함

## 소스 빌드

| 구분 | JAR | macOS 앱 |
|---|---|---|
| 비내장판 | `gradle --offline jar` | `gradle --offline macApp` |
| 내장판 | `gradle --offline fullJar` | `gradle --offline fullMacApp` |

내장판 빌드 시 [Gradle 8.14.9](https://services.gradle.org/distributions/gradle-8.14.9-bin.zip)와 [Gradle 9.9.3](https://services.gradle.org/distributions/gradle-9.9.3-bin.zip)의 배포 ZIP을 `tools`에 복사함. JAR은 `build/libs`, macOS 앱은 `build/macos` 하위에 생성됨

## 라이선스

[BSD 3-Clause](LICENSE) · [나눔바른고딕](src/main/resources/com/dalae37/amazingant/fonts/LICENSE.txt) · [Apache Ant](https://ant.apache.org/license.html) · [Gradle](https://docs.gradle.org/current/userguide/licenses.html)

## 개발

이 프로젝트는 OpenAI Codex를 활용하여 개발되었습니다.
