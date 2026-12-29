package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.w3c.dom.Element;

import static com.dalae37.amazingant.GradleGenerator.*;

final class EclipseLaunch {
	private static final String JAVA = "org.eclipse.jdt.launching.";
	private static final String DEBUG = "org.eclipse.debug.core.";
	private final Map<String, Launch> tasks = new LinkedHashMap<>();

	private static final class Launch {
		final String file;
		String main = "", directory = ".";
		boolean inherit = true, firstThread;
		final List<String> args = new ArrayList<>(), vm = new ArrayList<>();
		final Map<String, String> environment = new LinkedHashMap<>();

		Launch(String file) {
			this.file = file;
		}
	}

	void Scan(Project p, String file) throws IOException {
		Launch launch = new Launch(file);
		try (InputStream in = Files.newInputStream(Safe.Local(p.root, file), LinkOption.NOFOLLOW_LINKS)) {
			Element root = Safe.Xml(Safe.Read(in, 2 * Safe.MB));
			if (!root.getTagName().equals("launchConfiguration") || !(JAVA + "localJavaApplication").equals(root.getAttribute("type"))) {
				throw new IOException("로컬 Java 애플리케이션 외 실행 설정");
			}
			Set<String> keys = new HashSet<>();
			for (Element entry : Safe.Children(root)) {
				Safe.Check();
				String key = entry.getAttribute("key");
				if (key.isEmpty() || !keys.add(key)) {
					throw new IOException("실행 설정 항목 누락 또는 중복");
				}
				Read(p, launch, entry, key);
			}
			if (launch.main.isEmpty()) {
				throw new IOException("메인 클래스 누락");
			}
		} catch (IOException e) {
			throw new IOException(file + "  " + Safe.Error(e));
		} catch (IllegalArgumentException e) {
			throw new IOException(file + "  실행 설정 형식 확인 필요");
		}
		// 폴더가 다르거나 특수문자를 제거한 뒤 같은 이름이 되는 경우에도 실행 설정을 모두 유지
		StringBuilder name = new StringBuilder("run");
		String base = Paths.get(file).getFileName().toString();
		for (String word : base.substring(0, base.lastIndexOf('.')).split("[^\\p{L}\\p{N}]+")) {
			if (!word.isEmpty()) {
				name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
			}
		}
		if (name.length() == 3) {
			name.append("Main");
		}
		String task = name.toString();
		for (int i = 2; tasks.containsKey(task); i++) {
			task = name + "_" + i;
		}
		tasks.put(task, launch);
	}

	private static void Read(Project p, Launch launch, Element e, String key) throws IOException {
		switch (key) {
			case JAVA + "MAIN_TYPE":
				String main = Value(e, "stringAttribute").trim();
				if (main.length() > 1024 || !main.matches("\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*(?:\\.\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)*")) {
					throw new IOException("메인 클래스 형식 확인 필요");
				}
				launch.main = main;
				return;
			case JAVA + "PROJECT_ATTR":
				String name = Value(e, "stringAttribute");
				if (!name.isEmpty() && !Owns(p, name)) {
					throw new IOException("다른 프로젝트의 실행 설정");
				}
				return;
			case JAVA + "PROGRAM_ARGUMENTS":
				Arguments(Value(e, "stringAttribute"), launch.args, false);
				return;
			case JAVA + "VM_ARGUMENTS":
				Arguments(Value(e, "stringAttribute"), launch.vm, true);
				return;
			case JAVA + "WORKING_DIRECTORY":
				launch.directory = Directory(p, Value(e, "stringAttribute"));
				return;
			case DEBUG + "environmentVariables":
				if (!e.getTagName().equals("mapAttribute")) {
					throw new IOException("환경 변수 형식 확인 필요");
				}
				for (Element entry : Safe.Children(e)) {
					String k = entry.getAttribute("key"), v = Value(entry, "mapEntry");
					CheckValue(k + "=" + v);
					if (!k.matches("[A-Za-z_][A-Za-z0-9_]*") || k.matches("(?i)PATH|CLASSPATH|JAVA_HOME|JDK_JAVA_OPTIONS|_JAVA_OPTIONS|JAVA_TOOL_OPTIONS|LD_.*|DYLD_.*")
							|| launch.environment.put(k, v) != null) {
						throw new IOException("환경 변수 설정 확인 필요");
					}
				}
				return;
			case DEBUG + "appendEnvironmentVariables":
				launch.inherit = BooleanValue(e);
				return;
			case JAVA + "DEFAULT_CLASSPATH":
			case JAVA + "DEFAULT_MODULE_CLI_OPTIONS":
				if (!BooleanValue(e)) {
					throw new IOException("사용자 지정 클래스패스 또는 모듈 설정");
				}
				return;
			case JAVA + "JRE_CONTAINER":
				String jre = Value(e, "stringAttribute");
				if (!jre.isEmpty() && !jre.equals(JAVA + "JRE_CONTAINER")) {
					throw new IOException("별도 실행 JRE 확인 필요");
				}
				return;
			case JAVA + "MODULE_NAME":
				if (!Value(e, "stringAttribute").isEmpty()) {
					throw new IOException("모듈 실행 설정 확인 필요");
				}
				return;
			case JAVA + "ATTR_ATTR_USE_START_ON_FIRST_THREAD":
			case JAVA + "ATTR_USE_START_ON_FIRST_THREAD":
				launch.firstThread = BooleanValue(e);
				return;
			case DEBUG + "ATTR_FORCE_SYSTEM_CONSOLE_ENCODING":
			case JAVA + "ATTR_ATTR_USE_ARGFILE":
			case JAVA + "ATTR_USE_ARGFILE":
			case JAVA + "ATTR_USE_CLASSPATH_ONLY_JAR":
				if (BooleanValue(e)) {
					throw new IOException("별도 실행 옵션 확인 필요");
				}
				return;
			// 실행 파일과 무관한 IDE 화면, 소스 연결 및 실행 이력 정보
			case DEBUG + "MAPPED_RESOURCE_PATHS":
			case DEBUG + "MAPPED_RESOURCE_TYPES":
			case DEBUG + "source_locator_id":
			case DEBUG + "source_locator_memento":
			case JAVA + "ATTR_SHOW_CODEDETAILS_IN_EXCEPTION_MESSAGES":
			case JAVA + "ATTR_EXCLUDE_TEST_CODE":
			case JAVA + "EXCLUDE_TEST_CODE":
			case JAVA + "SHORTEN_COMMAND_LINE":
			case JAVA + "STOP_IN_MAIN":
			case "org.eclipse.debug.ui.favoriteGroups":
			case "org.eclipse.debug.ui.ATTR_LAUNCH_IN_BACKGROUND":
			case "org.eclipse.debug.ui.ATTR_CONSOLE_OUTPUT_ON":
				return;
			default:
				throw new IOException("지원하지 않는 실행 설정 항목");
		}
	}

	private static String Value(Element e, String type) throws IOException {
		if (!e.getTagName().equals(type) || !e.hasAttribute("value") || !Safe.Children(e).isEmpty()) {
			throw new IOException("실행 설정 값 형식 확인 필요");
		}
		return e.getAttribute("value");
	}

	private static boolean BooleanValue(Element e) throws IOException {
		String value = Value(e, "booleanAttribute");
		if (!value.equals("true") && !value.equals("false")) {
			throw new IOException("실행 설정 값 확인 필요");
		}
		return Boolean.parseBoolean(value);
	}

	static boolean Owns(Project p, String name) throws IOException {
		Path xml = Safe.Local(p.root, ".project");
		if (Files.isRegularFile(xml, LinkOption.NOFOLLOW_LINKS)) {
			for (Element item : Safe.Children(Safe.Xml(Safe.Read(xml)))) {
				if (item.getTagName().equals("name") && !item.getTextContent().trim().isEmpty()) {
					return name.equals(item.getTextContent().trim());
				}
			}
		}
		return name.equals(p.name) || name.equals(p.root.getFileName().toString());
	}

	private static String Directory(Project p, String value) throws IOException {
		if (value.isEmpty()) {
			return ".";
		}
		String dir = value.replace('\\', '/');
		String location = "${project_loc}", workspace = "${workspace_loc:/";
		try {
			if (dir.equals(location) || dir.startsWith(location + "/")) {
				dir = "." + dir.substring(location.length());
			} else if (dir.startsWith(workspace)) {
				int end = dir.indexOf('}');
				if (end < 0 || end + 1 < dir.length() && dir.charAt(end + 1) != '/') {
					throw new IOException();
				}
				String[] parts = dir.substring(workspace.length(), end).split("/", 2);
				if (!Owns(p, parts[0])) {
					throw new IOException();
				}
				dir = (parts.length == 2 ? parts[1] : ".") + dir.substring(end + 1);
			} else if (Paths.get(dir).isAbsolute()) {
				dir = p.root.relativize(Paths.get(dir)).toString();
				if (dir.isEmpty()) {
					dir = ".";
				}
			}
			Path work = Safe.Local(p.root, dir);
			if (work.startsWith(p.root.resolve(".settings")) || !Files.isDirectory(work, LinkOption.NOFOLLOW_LINKS)
					|| !work.equals(work.toRealPath()) || !Safe.Redact(dir).equals(dir)) {
				throw new IOException();
			}
			return Safe.Relative(dir);
		} catch (IllegalArgumentException | IOException e) {
			throw new IOException("프로젝트 내부 작업 폴더 확인 필요");
		}
	}

	private static void CheckValue(String value) throws IOException {
		if (!value.equals(Safe.Redact(value)) || value.matches("(?is).*(passphrase|bearer\\b|auth[_-]?key|-----BEGIN ).*")) {
			throw new IOException("실행 인자 또는 환경 변수에 민감정보 포함");
		}
		String path = value.replace('\\', '/');
		if (value.contains("${") || value.matches("(?s).*[\\p{Cntrl}].*")
				|| path.matches("(?is).*(?:^|=|\\s)(?:[a-z]:/|/|@|[a-z]+://).*")
				|| path.matches("(?s).*(?:^|=|/|\\s)\\.\\.(?:/|$).*")) {
			throw new IOException("실행 인자의 외부 경로 또는 변수 확인 필요");
		}
	}

	// 셸을 거치지 않고 공백, 인용 부호와 빈 인자를 구분해 JavaExec에 각각 전달
	private static void Arguments(String text, List<String> args, boolean vm) throws IOException {
		StringBuilder word = new StringBuilder();
		char quote = 0;
		boolean started = false;
		for (int i = 0; i <= text.length(); i++) {
			char c = i < text.length() ? text.charAt(i) : ' ';
			if (c == '\\' && i + 1 < text.length() && quote != '\''
					&& (text.charAt(i + 1) == '"' || text.charAt(i + 1) == '\'' && quote == 0
					|| Character.isWhitespace(text.charAt(i + 1)) && quote == 0 || text.charAt(i + 1) == '\\')) {
				word.append(text.charAt(++i));
			} else if (c == '"' || c == '\'') {
				if (quote == 0) {
					quote = c;
				} else if (quote == c) {
					quote = 0;
				} else {
					word.append(c);
				}
			} else if (Character.isWhitespace(c) && quote == 0) {
				if (started) {
					String value = word.toString();
					CheckValue(value);
					if (vm && !VmArgument(value)) {
						throw new IOException("사용자 지정 JVM 옵션 확인 필요");
					}
					args.add(value);
					word.setLength(0);
					started = false;
				}
				continue;
			} else {
				word.append(c);
			}
			started = true;
		}
		if (quote != 0) {
			throw new IOException("실행 인자 인용 부호 확인 필요");
		}
	}

	private static boolean VmArgument(String value) {
		if (value.matches("-X(?:ms|mx|ss)\\d+[kKmMgG]?|-ea|-da|-esa|-dsa|-enableassertions|-disableassertions")) {
			return true;
		}
		if (!value.matches("-D[A-Za-z_][\\w.-]*(?:=.*)?")) {
			return false;
		}
		String name = value.substring(2).split("=", 2)[0];
		return !name.matches("(?i)(?:java|javax|jdk|sun|com\\.sun|user|os)\\..*|(?:file|path|line)\\.separator")
				|| name.matches("java\\.awt\\.headless|user\\.(?:language|country|timezone)");
	}

	Set<String> Directories() {
		Set<String> paths = new LinkedHashSet<>();
		tasks.values().forEach(launch -> paths.add(launch.directory));
		return paths;
	}

	String Summary() {
		StringJoiner result = new StringJoiner("\n");
		tasks.forEach((task, launch) -> result.add(launch.file + "  →  " + task + "  " + launch.main + "  (프로그램 인자 "
				+ launch.args.size() + "개, JVM 옵션 " + launch.vm.size() + "개, 환경 변수 " + launch.environment.size() + "개)"));
		return result.toString();
	}

	// 빌드와 JAR 검증 과정에서는 실행하지 않고 사용자가 태스크를 직접 지정한 경우에만 시작
	void Generate(StringBuilder out) {
		tasks.forEach((task, launch) -> {
			out.append("\ntasks.register(").append(Quote(task)).append(", JavaExec) {\n\tgroup = 'application'\n")
					.append("\tclasspath = sourceSets.main.runtimeClasspath\n\tmainClass = ").append(Quote(launch.main)).append("\n");
			if (!launch.args.isEmpty()) {
				out.append("\targs(").append(Values(launch.args)).append(")\n");
			}
			if (!launch.vm.isEmpty()) {
				out.append("\tjvmArgs(").append(Values(launch.vm)).append(")\n");
			}
			if (launch.firstThread) {
				out.append("\tif (System.getProperty('os.name').startsWith('Mac')) {\n\t\tjvmArgs('-XstartOnFirstThread')\n\t}\n");
			}
			if (!launch.inherit) {
				out.append("\tsetEnvironment([:])\n");
			}
			launch.environment.forEach((key, value) -> out.append("\tenvironment(").append(Quote(key))
					.append(", ").append(Quote(value)).append(")\n"));
			if (!launch.directory.equals(".")) {
				out.append("\tworkingDir = file(").append(Quote(launch.directory)).append(")\n");
			}
			out.append("}\n");
		});
	}
}
