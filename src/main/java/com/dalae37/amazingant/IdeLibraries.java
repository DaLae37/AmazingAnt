package com.dalae37.amazingant;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.w3c.dom.Element;

final class IdeLibraries {
	private static final String CODE = "VS Code  .vscode/settings.json  ·  java.project.referencedLibraries";
	private static final String ANT = "컴파일에 필요한 JAR만 build.xml의 javac 클래스패스에 지정하세요.";
	private final Set<String> details = new LinkedHashSet<>();
	private final Set<Path> seen = new HashSet<>();

	String Summary() {
		return String.join("\n", details);
	}

	private void Warn(Project p, String file, String reason, String fix) {
		details.add(p.Issue(false, file, reason, fix));
	}

	// 경로와 변수명은 설정을 찾을 수 있도록 표시하고 접속 주소와 민감정보는 제외
	private static String Value(String value) {
		if (value.length() > 512 || value.contains("://") || value.startsWith("//") || value.contains("@")
				|| value.matches("(?s).*[=&#\\p{Cntrl}].*") || !value.equals(Safe.Redact(value))) {
			return "[값 생략]";
		}
		return value.isEmpty() ? "[빈 값]" : value;
	}

	// Ant 클래스패스 순서를 유지하고 다른 IDE에서 추가되는 JAR도 동일하게 승인 및 해시 확인
	private void Add(Project p, String file, String path, String fix) {
		Safe.Check();
		try {
			path = path.replace('\\', '/');
			if (path.length() > 4096 || !Safe.Redact(path).equals(path) || path.contains("://") || path.contains("$")) {
				throw new IOException("동적 경로 또는 민감정보가 포함된 JAR");
			}
			Path source = EclipseClasspath.Resolve(p.root, path);
			if (seen.contains(source)) {
				details.add(file + "  " + source + "  [중복]");
				return;
			}
			if (seen.size() >= 2000) {
				throw new IOException("JAR 참조 수 초과");
			}
			String name = p.eclipse.Add(p, source, false);
			p.libraryLocations.putIfAbsent(name, file + "  ·  " + Value(path));
			seen.add(source);
			details.add(file + "  " + source + "\n    → " + name + (p.eclipse.added.contains(name) ? "  [추가]" : "  [기존]"));
		} catch (IOException | IllegalArgumentException e) {
			String value = Value(path);
			Warn(p, file + "  ·  " + value, value.equals("[값 생략]") ? "로컬 JAR 경로를 확인할 수 없습니다." : Safe.Error(e), fix);
		}
	}

	private static List<Path> FilesIn(Path dir, String glob) throws IOException {
		List<Path> list = new ArrayList<>();
		if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
			try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, glob)) {
				for (Path path : files) {
					Safe.Check();
					if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
						if (list.size() >= 512) {
							throw new IOException("IDE 설정 파일 수 초과");
						}
						list.add(path);
					}
				}
			}
		}
		Collections.sort(list);
		return list;
	}

	private static List<Element> Children(Element root, String name) {
		List<Element> items = Safe.Children(root);
		items.removeIf(e -> !name.equals(e.getTagName()));
		return items;
	}

	private void Roots(Project p, String file, Element library) {
		// SOURCES와 JAVADOC는 컴파일 대상에서 제외
		file += "  ·  CLASSES / root@url";
		String fix = "컴파일에 필요하면 IntelliJ의 Libraries에서 실제 JAR을 연결하세요. 경로 예시  jar://$PROJECT_DIR$/lib/example.jar!/";
		List<Element> classes = Children(library, "CLASSES");
		if (classes.size() != 1 || Children(classes.get(0), "root").isEmpty()) {
			Warn(p, file, "IntelliJ 라이브러리의 클래스 경로가 없거나 여러 개입니다.", fix);
			return;
		}
		for (Element item : Children(classes.get(0), "root")) {
			String url = item.getAttribute("url");
			if (!url.startsWith("jar://") || !url.endsWith("!/")) {
				Warn(p, file, "IntelliJ의 JAR 이외 경로는 자동으로 추가할 수 없습니다.", fix);
				continue;
			}
			String path = url.substring(6, url.length() - 2);
			if (path.startsWith("$PROJECT_DIR$/") || path.startsWith("$MODULE_DIR$/")) {
				path = path.substring(path.indexOf('/') + 1);
			}
			try {
				Add(p, file, URLDecoder.decode(path.replace("+", "%2B"), "UTF-8"), fix);
			} catch (IllegalArgumentException | IOException e) {
				Warn(p, file + "  ·  " + Value(path), "IntelliJ JAR 경로 인코딩 오류", fix);
			}
		}
	}

	private Element IdeaXml(Path file, String name) throws IOException {
		try {
			return Safe.Xml(Safe.Read(file));
		} catch (IOException e) {
			throw new IOException(name + "  " + Safe.Error(e), e);
		}
	}

	private void Idea(Project p) throws IOException {
		List<Path> modules = FilesIn(p.root, "*.iml");
		Path dir = Safe.Local(p.root, ".idea/libraries");
		if (modules.isEmpty()) {
			if (Files.exists(dir) || Files.exists(Safe.Local(p.root, ".idea/modules.xml"))) {
				Warn(p, "IntelliJ IDEA  .idea/modules.xml", "프로젝트 루트에 *.iml이 없어 사용할 라이브러리를 판단할 수 없습니다.",
						"해당 모듈의 Dependencies를 확인하고 " + ANT);
			}
			return;
		}
		if (modules.size() != 1) {
			Warn(p, "IntelliJ IDEA  *.iml  ·  " + modules.size() + "개", "모듈이 여러 개라 사용할 모듈을 확인할 수 없습니다.",
					"Ant로 빌드할 모듈의 Dependencies를 확인하고 " + ANT);
			return;
		}
		String file = "IntelliJ IDEA  " + modules.get(0).getFileName();
		Element module = IdeaXml(modules.get(0), file);
		if (!module.getTagName().equals("module")) {
			throw new IOException(file + "  IntelliJ 모듈 형식 오류");
		}
		details.add(file);
		Map<String, Element> libraries = new HashMap<>();
		Map<String, String> files = new HashMap<>();
		for (Path path : FilesIn(dir, "*.xml")) {
			String source = ".idea/libraries/" + path.getFileName();
			Element component = IdeaXml(path, source);
			for (Element lib : Children(component, "library")) {
				String name = lib.getAttribute("name");
				libraries.put(name, libraries.containsKey(name) ? null : lib);
				files.put(name, source);
			}
		}
		boolean found = false;
		for (Element component : Children(module, "component")) {
			if (!component.getAttribute("name").equals("NewModuleRootManager")) {
				continue;
			}
			found = true;
			for (Element entry : Children(component, "orderEntry")) {
				Safe.Check();
				String type = entry.getAttribute("type"), scope = entry.getAttribute("scope");
				if (scope.equals("TEST") || scope.equals("RUNTIME") || type.equals("jdk")
						|| type.equals("inheritedJdk") || type.equals("sourceFolder")) {
					continue;
				}
				String name = entry.getAttribute(type.equals("module") ? "module-name" : "name");
				String location = file + "  ·  orderEntry  " + Value(type) + (name.isEmpty() ? "" : "  " + Value(name));
				if (!scope.isEmpty() && !scope.equals("COMPILE")) {
					Warn(p, location, "scope가 " + Value(scope) + "인 의존성은 자동 추가하지 않습니다.", ANT);
				} else if (type.equals("module-library") && Children(entry, "library").size() == 1) {
					Roots(p, location, Children(entry, "library").get(0));
				} else if (type.equals("library") && entry.getAttribute("level").equals("project")
						&& libraries.get(name) != null) {
					Roots(p, location + "  ·  " + files.get(name), libraries.get(name));
				} else {
					Warn(p, location, "IntelliJ 모듈 또는 라이브러리 참조를 JAR로 확인할 수 없습니다.",
							type.equals("library") ? ".idea/libraries/*.xml에 같은 이름의 프로젝트 라이브러리가 하나만 있는지 확인하세요. " + ANT : ANT);
				}
			}
		}
		if (!found) {
			Warn(p, file + "  ·  NewModuleRootManager", "IntelliJ 모듈의 의존성 설정이 없습니다.", ANT);
		}
	}

	private void NetBeans(Project p, Path file) throws IOException {
		String name = "NetBeans  nbproject/project.properties";
		Properties props = new Properties();
		props.load(new ByteArrayInputStream(Safe.Read(file)));
		details.add(name);
		String cp = props.getProperty("javac.classpath", "").trim();
		String fix = "컴파일에 필요하면 javac.classpath에 실제 JAR의 상대 경로를 넣거나 file.reference.* 값을 수정하세요. 경로 예시  lib/example.jar";
		// javac.test.classpath, run.classpath와 참조되지 않은 file.reference는 사용하지 않음
		int from = 0;
		for (int i = 0; i <= cp.length(); i++) {
			char c = i == cp.length() ? ';' : cp.charAt(i);
			if (c != ';' && c != ':' || c == ':' && i == from + 1 && Character.isLetter(cp.charAt(from))) {
				continue;
			}
			String path = cp.substring(from, i).trim();
			from = i + 1;
			if (path.isEmpty()) {
				continue;
			}
			String location = name + "  ·  javac.classpath";
			if (path.startsWith("${file.reference.") && path.endsWith("}")) {
				location += "  ·  " + Value(path);
				path = props.getProperty(path.substring(2, path.length() - 1), "");
			}
			if (path.isEmpty() || path.contains("$")) {
				Warn(p, location, "라이브러리 변수를 로컬 JAR로 확인할 수 없습니다.  " + Value(path), fix);
			} else {
				Add(p, location, path, fix);
			}
		}
		String processor = props.getProperty("javac.processorpath", "").trim();
		if (!processor.isEmpty() && !processor.equals("${javac.classpath}")) {
			Warn(p, name + "  ·  javac.processorpath  " + Value(processor), "프로세서 전용 경로는 별도로 가져오지 않습니다.",
					"소스 생성에 필요한 JAR을 컴파일러 확장 승인 목록에서 확인하세요. 누락된 프로세서는 전환 후 Gradle의 annotationProcessor에 지정하세요.");
		}
	}

	private List<String> Patterns(Project p, Object value, String key) throws IOException {
		List<String> result = new ArrayList<>();
		if (!(value instanceof List) || ((List<?>)value).size() > 500) {
			throw new IOException(key + "  JAR 경로를 최대 500개의 문자열 배열로 지정해야 합니다.");
		}
		for (Object item : (List<?>)value) {
			if (!(item instanceof String)) {
				throw new IOException(key + "  JAR 경로는 문자열이어야 합니다.");
			}
			String path = ((String)item).replace('\\', '/');
			if (path.startsWith("./")) {
				path = path.substring(2);
			}
			if (path.isEmpty() || path.length() > 4096 || path.matches("(?s).*[\\p{Cntrl}\\[\\]{}!$].*")
					|| path.contains("://") || path.startsWith("//") || path.replaceAll("[^*?]", "").length() > 8) {
				// 해석할 수 없는 제외 조건을 무시하면 사용자가 제외한 라이브러리까지 추가될 수 있음
				if (!key.equals("include")) {
					throw new IOException(key + "  " + Value(path) + "  제외 경로 또는 소스 연결을 해석할 수 없어 JAR 목록을 건너뜁니다.");
				}
				Warn(p, CODE + "  ·  include  " + Value(path), "외부 변수 또는 지원하지 않는 패턴이 있어 이 항목을 제외했습니다.",
						"필요한 JAR은 변수를 풀어 프로젝트 기준 경로로 지정하세요. 패턴 예시  lib/**/*.jar");
				continue;
			}
			result.add(path);
		}
		return result;
	}

	private void Code(Project p, Path path) throws IOException {
		String file = CODE;
		String text = SourceEncoding.Decode(Safe.Read(path), StandardCharsets.UTF_8);
		if (text == null) {
			throw new IOException("VS Code 설정의 UTF-8 인코딩 확인 필요");
		}
		Map<?, ?> settings = new Json(text).Read();
		String key = "java.project.referencedLibraries";
		if (!settings.containsKey(key)) {
			return;
		}
		details.add(file);
		Object refs = settings.get(key);
		List<String> excludes = new ArrayList<>();
		if (refs instanceof Map) {
			Map<?, ?> config = (Map<?, ?>)refs;
			if (config.containsKey("exclude")) {
				excludes.addAll(Patterns(p, config.get("exclude"), "exclude"));
			}
			if (config.containsKey("sources")) {
				if (!(config.get("sources") instanceof Map)) {
					throw new IOException("sources에 JAR 경로와 소스 JAR 경로를 짝지어 지정해야 합니다.");
				}
				for (Object source : ((Map<?, ?>)config.get("sources")).values()) {
					excludes.addAll(Patterns(p, Collections.singletonList(source), "sources"));
				}
			}
			refs = config.get("include");
			file += "  ·  include";
		}
		// 개별 경로는 직접 확인하고 와일드카드 탐색은 프로젝트 안으로 한정
		List<Path> files = null;
		String fix = "컴파일에 필요한 JAR이 지정한 경로에 있는지 확인하고 실제 위치에 맞게 경로를 수정하세요.";
		for (String pattern : Patterns(p, refs, "include")) {
			if (!pattern.contains("*") && !pattern.contains("?")) {
				if (!AntAnalyzer.Match(excludes, pattern)) {
					Add(p, file, pattern, fix);
				}
				continue;
			}
			if (pattern.contains("..") || pattern.startsWith("/") || pattern.contains(":")) {
				Warn(p, file + "  ·  " + Value(pattern), "프로젝트 밖에서는 와일드카드를 검색하지 않습니다.",
						"필요한 외부 JAR은 파일별로 지정하세요. 경로 예시  ../shared/example.jar");
				continue;
			}
			if (files == null) {
				files = Safe.Paths(p.root, null);
				Collections.sort(files);
			}
			for (Path jar : files) {
				Safe.Check();
				String relative = p.root.relativize(jar).toString().replace('\\', '/');
				if (relative.endsWith(".jar") && !relative.endsWith("-sources.jar") && !relative.endsWith("-javadoc.jar")
						&& !relative.endsWith("-tests.jar") && !relative.startsWith("build-gradle/") && !relative.equals(p.jar)
						&& AntAnalyzer.Match(Collections.singletonList(pattern), relative) && !AntAnalyzer.Match(excludes, relative)) {
					Add(p, file + "  ·  " + Value(pattern), relative, fix);
				}
			}
		}
	}

	void Scan(Project p) throws IOException {
		try {
			Idea(p);
		} catch (IOException | IllegalArgumentException e) {
			Warn(p, "IntelliJ IDEA  *.iml / .idea/libraries", Safe.Error(e),
					"모듈과 라이브러리의 XML 형식을 확인하세요. " + ANT);
		}
		Path netbeans = Safe.Local(p.root, "nbproject/project.properties");
		if (Files.isRegularFile(netbeans, LinkOption.NOFOLLOW_LINKS)) {
			try {
				NetBeans(p, netbeans);
			} catch (IOException | IllegalArgumentException e) {
				Warn(p, "NetBeans  nbproject/project.properties", "프로젝트 속성 파일을 읽지 못했습니다.",
						"파일의 읽기 권한과 속성 형식을 확인한 후 javac.classpath와 file.reference.* 값을 확인하세요.");
			}
		} else if (Files.exists(Safe.Local(p.root, "nbproject/project.xml"))) {
			Warn(p, "NetBeans  nbproject/project.properties", "파일이 없어 javac.classpath를 확인할 수 없습니다.",
					"NetBeans 의존성이 필요하면 원본 프로젝트에서 해당 파일을 복구하세요. " + ANT);
		}
		Path code = Safe.Local(p.root, ".vscode/settings.json");
		if (Files.isRegularFile(code, LinkOption.NOFOLLOW_LINKS)) {
			try {
				Code(p, code);
			} catch (IOException | IllegalArgumentException e) {
				Warn(p, CODE, Safe.Error(e), "settings.json을 UTF-8로 저장하고 중복 키, 배열 형식과 프로젝트 기준 경로를 확인하세요.");
			}
		}
		for (String name : Arrays.asList("pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")) {
			if (Files.isRegularFile(p.root.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
				if (name.equals("pom.xml")) {
					Warn(p, name + "  ·  dependencies", "Maven 의존성을 자동으로 내려받지 않습니다.", ANT);
				} else {
					Warn(p, name, "기존 Gradle 설정이 있어 이 폴더에 적용할 수 없습니다.",
							"기존 설정을 보존하세요. 이전 설정이 필요 없는 경우에만 Gradle 설정이 없는 별도 Ant 사본을 선택하세요.");
				}
			}
		}
		for (String mask : Arrays.asList("*.jpr", "*.jws", "*.ipr", "*.code-workspace")) {
			for (Path file : FilesIn(p.root, mask)) {
				String name = file.getFileName().toString();
				if (mask.equals("*.code-workspace")) {
					Warn(p, name + "  ·  settings", "VS Code 워크스페이스에 지정한 JAR은 추가하지 않습니다.",
							"필요한 JAR을 프로젝트의 .vscode/settings.json에서 java.project.referencedLibraries에 지정하세요.");
				} else {
					String ide = mask.equals("*.ipr") ? "IntelliJ IDEA" : "JDeveloper";
					Warn(p, name, ide + "의 이 설정 파일에서는 의존성을 가져오지 않습니다.",
							"프로젝트의 라이브러리 목록을 확인하고 " + ANT);
				}
			}
		}
	}

	// VS Code 설정의 주석과 마지막 쉼표를 허용하되 문자열이나 주석 속의 키는 설정으로 해석하지 않음
	private static final class Json {
		private final String text;
		private int pos, count;

		Json(String text) {
			this.text = text;
			pos = text.startsWith("\ufeff") ? 1 : 0;
		}

		private IOException Invalid() {
			return new IOException("settings.json 형식 오류 또는 처리 한도 초과");
		}

		private boolean Take(char c) {
			if (pos < text.length() && text.charAt(pos) == c) {
				pos++;
				return true;
			}
			return false;
		}

		private void Space() throws IOException {
			while (pos < text.length()) {
				if (Character.isWhitespace(text.charAt(pos))) {
					pos++;
				} else if (text.startsWith("//", pos)) {
					while (pos < text.length() && text.charAt(pos) != '\n' && text.charAt(pos) != '\r') {
						pos++;
					}
				} else if (text.startsWith("/*", pos)) {
					pos = text.indexOf("*/", pos + 2);
					if (pos < 0) {
						throw Invalid();
					}
					pos += 2;
				} else {
					return;
				}
			}
		}

		private String StringValue() throws IOException {
			Space();
			if (!Take('"')) {
				throw Invalid();
			}
			StringBuilder result = new StringBuilder();
			while (pos < text.length()) {
				char c = text.charAt(pos++);
				if (c == '"') {
					return result.toString();
				}
				if (c < 32) {
					throw Invalid();
				}
				if (c == '\\') {
					if (Take('u')) {
						if (pos + 4 > text.length() || !text.substring(pos, pos + 4).matches("[0-9a-fA-F]{4}")) {
							throw Invalid();
						}
						c = (char)Integer.parseInt(text.substring(pos, pos + 4), 16);
						pos += 4;
					} else {
						int index = pos < text.length() ? "\"\\/bfnrt".indexOf(text.charAt(pos++)) : -1;
						if (index < 0) {
							throw Invalid();
						}
						c = "\"\\/\b\f\n\r\t".charAt(index);
					}
				}
				result.append(c);
			}
			throw Invalid();
		}

		private Object Value(int depth) throws IOException {
			Safe.Check();
			Space();
			if (depth > 32 || ++count > 50000 || pos == text.length()) {
				throw Invalid();
			}
			if (text.charAt(pos) == '"') {
				return StringValue();
			}
			boolean object = Take('{');
			if (!object && !Take('[')) {
				int start = pos;
				while (pos < text.length() && " \t\n\r,]}/".indexOf(text.charAt(pos)) < 0) {
					pos++;
				}
				if (!text.substring(start, pos).matches("true|false|null|-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")) {
					throw Invalid();
				}
				return Boolean.FALSE;
			}
			Map<String, Object> map = new LinkedHashMap<>();
			List<Object> list = new ArrayList<>();
			Space();
			char end = object ? '}' : ']';
			while (!Take(end)) {
				if (object) {
					String key = StringValue();
					Space();
					if (!Take(':') || map.put(key, Value(depth + 1)) != null) {
						throw Invalid();
					}
				} else {
					list.add(Value(depth + 1));
				}
				Space();
				if (!Take(',') && (pos == text.length() || text.charAt(pos) != end)) {
					throw Invalid();
				}
				Space();
			}
			return object ? map : list;
		}

		Map<?, ?> Read() throws IOException {
			Object result = Value(0);
			Space();
			if (!(result instanceof Map) || pos != text.length()) {
				throw Invalid();
			}
			return (Map<?, ?>)result;
		}
	}
}
