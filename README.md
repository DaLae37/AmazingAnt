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
2. **폴더 선택**에서 프로젝트 또는 상위 디렉터리를 선택하면 `build.xml`, IDE 설정과 Java 소스 인코딩을 분석함
3. 필요 시 **소스 인코딩** 열의 **변경**을 눌러 프로젝트별로 UTF-8, MS949(CP949), EUC-KR 중 하나를 지정함. 기본은 Ant 설정을 사용하며 미지정 시 UTF-8을 사용함
4. 대상 프로젝트를 체크하고 **검증 방식**에 따라 변환함

| 검증 방식 | 처리 내용 |
|---|---|
| Ant와 Gradle 빌드 후 비교 | **변환 및 검증**을 누르면 각각 빌드해 JAR을 비교함 |
| 검증 안 함 | **변환 준비**를 누르면 빌드와 JAR 비교를 생략함. 원본은 **프로젝트 적용** 단계에서 변경함 |

Ant에 없는 JAR은 경로를 확인하고 **JAR 사용 허용**을 누름. JAR의 `MANIFEST.MF`에 지정된 `Class-Path`도 재귀적으로 확인함. 검증 시 임시 사본의 Ant와 Gradle 빌드에 함께 반영함

| IDE | 확인 항목 |
|---|---|
| Eclipse | `.classpath`의 로컬 JAR과 JUnit 4. 컴파일 대상에서 사용하는 JUnit과 Hamcrest는 기존 클래스패스와 `lib`에서 확인함 |
| IntelliJ IDEA | 프로젝트 루트의 단일 `*.iml`과 `.idea/libraries`에 지정된 컴파일용 JAR |
| NetBeans | `nbproject/project.properties`의 `javac.classpath`와 `file.reference.*` |
| VS Code | `.vscode/settings.json`의 `java.project.referencedLibraries`와 포함·제외 조건 |

`.factorypath` 또는 JAR에서 찾은 어노테이션 프로세서와 javac 플러그인은 컴파일 시 코드를 실행할 수 있어 신뢰하는 경우에만 실행을 허용함. **검증 안 함**을 선택해도 JAR 사용과 컴파일러 확장 실행은 별도로 승인해야 함

Java Application 형식의 `*.launch`는 메인 클래스, 프로그램 인수, JVM 옵션, 환경 변수와 작업 폴더를 Gradle 실행 작업에 반영함. 검증 시 자동 실행하지 않으며 적용 후 `Demo.launch`는 `gradle --offline runDemo`로 실행함

변환할 소스가 있으면 파일별 인코딩을 확인하고 **인코딩 변환 허용**을 누름. 검증 시 임시 사본만 변환하며 인코딩을 판별할 수 없거나 문자 손실이 발생하면 적용을 보류함

기본 검증은 JAR 내부 콘텐츠와 확인 가능한 컴파일 클래스패스를 비교함. JAR에 포함된 `.java` 파일은 승인한 인코딩 변환만 **소스 인코딩 차이**로 구분함. 공백, 줄바꿈 등 내용이 달라지면 **소스 불일치**로 처리함

**설정 → 엄격 검증**은 JAR 전체의 SHA-256까지 일치해야 함. **JAR 비교**에서는 UTF-8, MS949(EUC-KR 호환)로 인코딩을 추정함

## 결과 확인 및 적용

**분석 상태**에서 **수정 필요** 또는 **확인 권장**을 누르면 **검토 내용**에 설정 파일과 해당 항목, 원인, 조치 방법이 표시됨

- **수정 필요**는 전환이 보류됨. 표시된 항목을 수정한 뒤 **폴더 선택**에서 같은 폴더를 다시 선택함
- **확인 권장**은 빌드에 필요한 의존성인지 확인함. 사용 여부가 불분명하면 **Ant와 Gradle 빌드 후 비교**로 먼저 검증함

프로젝트를 더블클릭하면 분석 결과와 빌드 로그, 불일치 파일을 확인할 수 있음. **보고서 저장**에서 CSV 또는 JSON으로 저장함

**프로젝트 적용**에서 백업 경로와 복사할 JAR, 변환할 소스, 삭제할 Ant 및 Eclipse 설정을 확인한 후 **백업 후 전환**을 누름. 검증을 생략한 경우 **검증 없이 백업 후 전환**을 누름

빌드나 비교에 실패했거나 주의 항목이 있는 상태에서 검증을 생략한 경우 **강제 전환**을 선택할 수 있음. 사유와 백업 경로를 확인하고 동의한 후 **백업 후 강제 전환**을 누름. 빌드가 실패할 수 있으며 검증 실패·생략 기록은 유지함

- 기존 폴더명에 `_ant`를 붙여 같은 상위 폴더에 백업함. 이미 있으면 `_ant_1`, `_ant_2` 순으로 생성함
- 기본 전환은 백업 후 프로젝트 루트의 `.classpath`, `.project`, `.factorypath` 파일과 `.settings` 폴더, 해당 프로젝트의 `*.launch` 파일을 삭제함. `.settings/.svn` 등 형상관리 정보와 다른 IDE 설정은 유지함
- 승인한 외부 JAR은 현재 폴더의 `lib`에 복사하고 Gradle에서 상대 경로로 참조함. 같은 이름의 JAR이 있으면 SHA-256이 같을 때만 재사용함
- 백업 후 현재 폴더의 컴파일 대상 Java 소스를 지정한 인코딩으로 변환함. 백업한 소스는 원본 인코딩을 유지함
- 현재 폴더에서 `build.xml`을 지우고 `build.gradle`과 `settings.gradle`을 생성함. 기본 전환은 확인된 Ant 전용 설정도 지우고 기존 JAR과 공용 리소스는 유지함

외부 JAR 원본은 변경하지 않음. 형상관리 정보와 `.gradle` 캐시는 현재 폴더에만 유지함. 상위 폴더를 다시 분석할 때 백업은 제외함

Gradle 설정을 생성할 수 없거나 승인이 필요한 항목이 남아 있으면 강제 전환할 수 없음. 기존 Gradle 설정이 있거나 분석 후 원본 또는 외부 JAR이 변경된 경우에도 적용을 보류함

전환 도중 실패하거나 취소하면 새로 복사한 JAR을 제거하고 소스, 설정과 정리한 파일을 복구함. 완료된 백업은 유지함

### Clean Project

**Ant와 Gradle 빌드 후 비교** 옆의 **Clean Project**를 체크하고 **변환 및 검증**을 누름. 기본 선택으로 정리한 임시 사본에서 Gradle 빌드와 JAR 비교에 성공한 프로젝트만 적용할 수 있음

**프로젝트 적용**을 누르면 프로젝트별로 파일과 폴더가 트리로 표시됨. 체크박스를 클릭하거나 스페이스 키를 눌러 삭제할 항목을 선택함

| 구분 | 대상 |
|---|---|
| 필수 삭제 | 프로젝트 루트의 `build.xml` |
| 기본 선택 | 이전 Ant 결과물, Ant 전용 설정, IDE 설정, `.DS_Store`, `Thumbs.db` 등. 컴파일 출력 폴더의 `.class`는 새로 빌드한 Ant JAR의 클래스와 상대 경로 및 SHA-256이 같을 때만 선택함 |
| 개별 선택 | `.tmp`, `.temp`, `.swp`, `.swo`, 이름이 `~`로 끝나는 파일과 재생성이 확인되지 않은 `.class`. 파일을 하나씩 체크해야 삭제됨 |
| 직접 선택 | 문서, 로그, 빈 폴더 등. 기본은 유지하며 상위 폴더를 체크하면 함께 선택됨 |
| 보호 | 빌드 입력, 소스, 환경설정, 라이브러리, 인증서, 실행 스크립트, SQL, 인터페이스 정의, 형상관리 정보, `.gradle` 캐시, 라이선스, 확인된 하위 프로젝트 등 |

- 폴더나 프로젝트를 체크하면 보호 항목과 개별 선택 항목은 제외함. 상위 항목을 해제하면 개별 선택도 해제됨. **기본값 복원**을 누르면 기본 선택으로 돌아감
- 프로젝트 루트의 `lib`와 하위 폴더에 있는 JAR은 사용 여부와 관계없이 모두 유지함. 미사용 JAR은 Gradle 클래스패스에 추가하지 않음
- 컴파일 출력 폴더와 기존 Ant JAR에 동일하게 남아 있는 클래스가 재빌드한 JAR에서 누락되면 적용을 보류함. 해당 클래스의 소스 또는 라이브러리를 확인함
- 백업 경로와 삭제 목록을 확인하고 **백업 후 전환 및 정리**를 누름. 선택이 바뀐 프로젝트는 임시 사본에서 Ant와 Gradle을 다시 빌드해 비교함. 검증에 성공하면 원본을 `_ant`에 백업하고 현재 폴더에서 체크한 항목만 삭제함

**JAR 비교 시 프로그램 실행과 외부 파일 사용 여부는 검증하지 않음.** 적용 전에 프로젝트에 파일을 쓰는 프로그램과 배치를 중지하고 실행에 필요한 파일은 체크를 해제함. 백업 이후 기록한 내용은 `_ant`에 남지 않음

프로그램 실행 시 기본값은 해제임. 검증 생략 및 강제 전환 시에는 사용할 수 없음

## 전환한 프로젝트 빌드

프로젝트 루트에서 `gradle --offline jar`를 실행함. JAR은 기존 파일명으로 `build-gradle/libs`에 생성됨. `build-gradle` 폴더를 지우고 다시 빌드할 때는 `gradle --offline clean jar`를 실행함

AmazingAnt 내장판을 사용해도 전환한 프로젝트를 명령어로 빌드하려면 Gradle을 별도로 설치해야 함. Gradle Wrapper는 생성하지 않음

## AmazingAnt 소스 빌드

| 구분 | JAR | macOS 앱 |
|---|---|---|
| 비내장판 | `gradle --offline jar` | `gradle --offline macApp` |
| 내장판 | `gradle --offline fullJar` | `gradle --offline fullMacApp` |

내장판 빌드 시 [Gradle 8.14.9](https://services.gradle.org/distributions/gradle-8.14.9-bin.zip)와 [Gradle 9.9.3](https://services.gradle.org/distributions/gradle-9.9.3-bin.zip)의 배포 ZIP을 `tools`에 복사함. JAR은 `build/libs`, macOS 앱은 `build/macos` 하위에 생성됨

## 라이선스

[BSD 3-Clause](LICENSE) · [나눔바른고딕](src/main/resources/com/dalae37/amazingant/fonts/LICENSE.txt) · [Apache Ant](https://ant.apache.org/license.html) · [Gradle](https://docs.gradle.org/current/userguide/licenses.html)

## 개발

이 프로젝트는 OpenAI Codex를 활용하여 개발되었습니다.
