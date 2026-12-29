package com.dalae37.amazingant;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

final class CleanProject {
	private static final Set<String> PROJECT = new HashSet<>(Arrays.asList("build.xml", ".project", "pom.xml",
			"build.gradle", "settings.gradle", "build.gradle.kts", "settings.gradle.kts", "build.gradle.dcl", "settings.gradle.dcl"));
	private static final Set<String> SCM = new HashSet<>(Arrays.asList(".gitignore", ".gitattributes", ".gitmodules",
			".hgignore", ".hgtags", ".hgsub", ".hgsubstate", ".bzrignore", ".cvsignore"));
	private static final Pattern UNSAFE = Pattern.compile("[\\p{Cntrl}\\u2028-\\u202e\\u2066-\\u2069]");
	private static final Pattern LICENSE = Pattern.compile("(?i)(license|licence|copying|notice|copyright)([._-].*)?");
	private static final Pattern SOURCE = Pattern.compile(".*\\.(java|kt|kts|scala|groovy|gradle|jsp|jspx|js|ts|c|cc|cpp|h|hpp|go|rs|py|rb|pl|php)");
	private static final Pattern LIBRARY = Pattern.compile(".*\\.(jar|war|ear|aar|dll|dylib|jnilib|lib|a|so(\\.\\d+)*)");
	private static final Pattern SCRIPT = Pattern.compile(".*\\.(sh|bash|zsh|ksh|csh|bat|cmd|ps1|vbs|sql|ddl|dml|pls|plsql)|"
			+ "(dockerfile|jenkinsfile|gradlew|mvnw)(\\..*)?");
	private static final Pattern SECURITY = Pattern.compile(".*\\.(jks|jceks|keystore|truststore|p12|pfx|pem|crt|cer|der|csr|key|gpg|p7b|p8)");
	private static final Pattern CONFIG = Pattern.compile(".*\\.(properties|props|xml|json|jsonc|ya?ml|ini|conf|config|cfg|toml|env|cnf|prefs|"
			+ "wsdl|xsd|dtd|xsl|xslt|xjb|proto|avsc|idl|layout|map|edmx|xq|xquery)|\\.env(\\..*)?");
	private static final Pattern IDE = Pattern.compile(".*\\.(iml|ipr|iws)|\\.(classpath|project|factorypath)");
	private static final Pattern TEMP = Pattern.compile(".*\\.(tmp|temp|swp|swo)|.*~|\\.ds_store|thumbs\\.db");

	static final class Entry {
		final boolean directory, selectable, defaultSelected;
		final String reason;

		Entry(boolean directory, boolean selectable, boolean defaultSelected, String reason) {
			this.directory = directory;
			this.selectable = selectable;
			this.defaultSelected = defaultSelected;
			this.reason = reason;
		}

		@Override
		public boolean equals(Object other) {
			if (!(other instanceof Entry)) {
				return false;
			}
			Entry item = (Entry)other;
			return directory == item.directory && selectable == item.selectable && defaultSelected == item.defaultSelected
					&& reason.equals(item.reason);
		}

		@Override
		public int hashCode() {
			return Objects.hash(directory, selectable, defaultSelected, reason);
		}
	}

	final Map<String, Entry> entries;
	final Set<String> selected;
	final List<String> files, directories;
	private final String fingerprint;

	// 화면에서 편집할 선택과 마지막으로 검증한 선택을 분리
	private CleanProject(Map<String, Entry> entries, Set<String> selected, List<String> files, List<String> directories, String fingerprint) {
		this.entries = Collections.unmodifiableMap(entries);
		this.selected = Collections.unmodifiableSet(selected);
		this.files = Collections.unmodifiableList(files);
		this.directories = Collections.unmodifiableList(directories);
		this.fingerprint = fingerprint;
	}

	String Summary() {
		return "Clean Project  ·  파일 " + files.size() + "개, 폴더 " + directories.size() + "개 정리";
	}

	static CleanProject Prepare(Project p, Path work) throws IOException {
		return Prepare(p, work, null, null);
	}

	static CleanProject Prepare(Project p, Path work, CleanProject previous, Set<String> selection) throws IOException {
		if (!work.equals(work.toRealPath()) || work.startsWith(p.root) || p.root.startsWith(work)
				|| Paths.get(System.getProperty("user.home")).toAbsolutePath().normalize().startsWith(p.root)) {
			throw new IOException("Clean Project 대상 경로 확인 필요");
		}
		Apply.CheckGradle(p);
		Map<String, Entry> entries = Plan(p);
		Set<String> selected = new LinkedHashSet<>();
		if (previous == null) {
			if (selection != null) {
				throw new IOException("정리 대상 검증 필요");
			}
			entries.forEach((name, entry) -> {
				if (entry.defaultSelected) {
					selected.add(name);
				}
			});
		} else {
			previous.CheckEntries(entries);
			previous.Validate(selection);
			selected.addAll(selection);
		}
		Validate(entries, selected);
		List<String> files = new ArrayList<>(), directories = new ArrayList<>();
		for (String name : selected) {
			(entries.get(name).directory ? directories : files).add(name);
		}
		Collections.sort(files);
		directories.sort(Collections.reverseOrder());
		// 트리에서 체크한 설정도 일반 파일과 동일하게 처리. 상위 폴더를 통째로 지우지 않음
		Apply.Write(work, p, true);
		for (String name : files) {
			Files.delete(Item(work, name, false));
		}
		for (String name : directories) {
			Files.delete(Item(work, name, true));
		}
		for (String name : Arrays.asList("buildSrc", "gradle", "gradle.properties")) {
			if (!Files.notExists(work.resolve(name), LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("기존 Gradle 설정이 남아 있어 자동 빌드를 보류합니다. 경로를 확인하세요.  " + name);
			}
		}
		return new CleanProject(entries, selected, files, directories, Safe.Snapshot(work, null));
	}

	// 보호 항목이나 트리에 없던 경로는 추가할 수 없고 남기는 자식이 있으면 부모 폴더도 남겨야 함
	void Validate(Set<String> selection) throws IOException {
		Validate(entries, selection);
	}

	private static void Validate(Map<String, Entry> entries, Set<String> selection) throws IOException {
		if (selection == null || !selection.contains("build.xml") || !entries.keySet().containsAll(selection)) {
			throw new IOException("삭제할 경로와 필수 Ant 설정을 확인하세요.");
		}
		for (Map.Entry<String, Entry> item : entries.entrySet()) {
			Safe.Check();
			String name = item.getKey();
			Entry entry = item.getValue();
			boolean remove = selection.contains(name);
			if (!entry.selectable && remove != entry.defaultSelected) {
				throw new IOException("필수 또는 보호 항목 선택 변경 불가  " + name);
			}
			int slash = name.lastIndexOf('/');
			if (!remove && slash > 0 && selection.contains(name.substring(0, slash))) {
				throw new IOException("남겨 둘 항목의 상위 폴더 삭제 불가  " + name);
			}
		}
	}

	private void CheckEntries(Map<String, Entry> current) throws IOException {
		if (!entries.equals(current)) {
			throw new IOException("Clean Project 정리 대상 변경. 재분석 필요");
		}
	}

	void CheckPlan(Project p) throws IOException {
		CheckEntries(Plan(p));
		Validate(selected);
	}

	void CheckResult(Path root) throws IOException {
		if (!fingerprint.equals(Safe.Snapshot(root, null))) {
			throw new IOException("Clean Project 검증 사본과 적용 결과가 다릅니다. 재분석 필요");
		}
	}

	// 파일명에 $가 포함된 내부 클래스도 처리. XML의 경로 표현식을 해석하지 않고 실제로 조사한 경로만 사용
	static Path Item(Path root, String name, boolean directory) throws IOException {
		Safe.Check();
		Path path = root.resolve(name);
		if (path.equals(root) || !path.startsWith(root) || !path.equals(path.normalize())
				|| UNSAFE.matcher(name).find()
				|| !root.relativize(path).toString().replace(File.separatorChar, '/').equals(name)) {
			throw new IOException("정리 경로 확인 필요  " + name);
		}
		for (Path part = path; !part.equals(root); part = part.getParent()) {
			if (Safe.Skip(part) || Files.isSymbolicLink(part)) {
				throw new IOException("보호 경로 또는 심볼릭 링크  " + name);
			}
		}
		if (!path.equals(path.toRealPath()) || !(directory ? Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
				: Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))) {
			throw new IOException("정리 경로 변경  " + name);
		}
		return path;
	}

	private static boolean Included(Path root, Path file, Project.Files set) {
		Path base = root.resolve(set.dir).normalize();
		if (!file.startsWith(base)) {
			return false;
		}
		String name = base.relativize(file).toString().replace(File.separatorChar, '/');
		return (set.includes.isEmpty() || AntAnalyzer.Match(set.includes, name)) && !AntAnalyzer.Match(set.excludes, name);
	}

	private static boolean Inside(Path root, Path path, Set<Path> folders) {
		for (Path part = path; !part.equals(root); part = part.getParent()) {
			if (folders.contains(part)) {
				return true;
			}
		}
		return false;
	}

	private static void Keep(Path root, Path path, Set<Path> keep) {
		while (path.startsWith(root) && keep.add(path) && !path.equals(root)) {
			path = path.getParent();
		}
	}

	// 결과 JAR의 Class-Path는 해당 JAR 폴더 기준. 외부 주소를 열거나 프로젝트 밖의 파일을 조회하지 않음
	private static Set<Path> Runtime(Project p) {
		Set<Path> jars = new HashSet<>();
		Path folder = p.root.resolve(p.jar).getParent();
		p.manifest.forEach((key, value) -> {
			if (key.equalsIgnoreCase("Class-Path")) {
				for (String token : value.split("\\s+")) {
					try {
						URI uri = URI.create(token);
						if (!uri.isAbsolute() && uri.getRawAuthority() == null && uri.getPath().toLowerCase(Locale.ROOT).endsWith(".jar")) {
							Path jar = Paths.get(uri.getPath());
							if (!jar.isAbsolute()) {
								jars.add(folder.resolve(jar).normalize());
							}
						}
					} catch (IllegalArgumentException ignored) {
						// 로컬 JAR로 확인할 수 없는 실행 전용 참조는 적용 전 정리 목록에서 확인
					}
				}
			}
		});
		return jars;
	}

	// 빌드 입력과 실행에 필요한 파일을 먼저 보호하고 확인할 수 없는 파일은 직접 선택할 때만 삭제
	private static Entry Classify(Project p, String path, String name, boolean required, boolean ide) {
		if (path.equals("build.xml")) {
			return new Entry(false, false, true, "Ant 빌드 파일");
		}
		if (required) {
			String reason = SOURCE.matcher(name).matches() ? "소스" : LIBRARY.matcher(name).matches() ? "라이브러리"
					: SCM.contains(name) ? "형상관리" : LICENSE.matcher(name).matches() ? "라이선스" : "빌드 입력";
			return new Entry(false, false, false, reason);
		}
		if (p.antFiles.contains(path)) {
			return new Entry(false, true, true, "Ant 빌드 설정");
		}
		if (path.equals(p.jar)) {
			return new Entry(false, true, true, "이전 Ant 결과물");
		}
		if (SOURCE.matcher(name).matches()) {
			return new Entry(false, false, false, "소스");
		}
		if (LIBRARY.matcher(name).matches()) {
			return new Entry(false, false, false, "라이브러리");
		}
		if (SCRIPT.matcher(name).matches() || SECURITY.matcher(name).matches()) {
			return new Entry(false, false, false, "실행 스크립트·SQL·인증서");
		}
		if (IDE.matcher(name).matches() || name.endsWith(".launch") && p.eclipseFiles.contains(path)
				|| ide && name.matches(".*\\.(xml|json|jsonc|prefs|properties|launch|iml|vscodeignore)")) {
			return new Entry(false, true, true, "IDE 설정");
		}
		if (CONFIG.matcher(name).matches()) {
			return new Entry(false, false, false, "설정·인터페이스 정의");
		}
		if (name.endsWith(".class")) {
			return new Entry(false, true, true, "컴파일 결과");
		}
		if (TEMP.matcher(name).matches()) {
			return new Entry(false, true, true, "임시 파일");
		}
		if (path.startsWith("build-gradle/")) {
			return new Entry(false, true, true, "Gradle 빌드 결과");
		}
		return new Entry(false, true, false, "직접 선택");
	}

	private static Map<String, Entry> Plan(Project p) throws IOException {
		Path root = p.root;
		Map<String, Entry> entries = new TreeMap<>();
		Set<Path> keep = new HashSet<>(), projects = new HashSet<>(), retained = new HashSet<>();
		List<Project.Files> inputs = new ArrayList<>(p.resources);
		// 컴파일 결과는 Gradle에서 새로 생성. JAR에 직접 넣는 소스와 리소스는 별도 입력
		p.contents.stream().filter(set -> !set.dir.equals(p.classes)).forEach(inputs::add);
		for (Project.Files set : p.sources) {
			Keep(root, root.resolve(set.dir).normalize(), keep);
		}
		for (Project.Files set : inputs) {
			Keep(root, root.resolve(set.dir).normalize(), keep);
		}
		for (Collection<String> paths : Arrays.asList(p.classpath, p.factory.jars, p.eclipse.copies.keySet(),
				p.charset.changes.keySet(), p.launch.Directories())) {
			for (String name : paths) {
				Keep(root, Safe.Local(root, name), keep);
			}
		}
		for (Path jar : p.sharedJars) {
			Keep(root, jar, keep);
		}
		Set<Path> runtime = Runtime(p);
		Path lib = root.resolve("lib");

		List<Path> protectedPaths = new ArrayList<>();
		List<Path> paths = Safe.Paths(root, protectedPaths);
		for (Path item : protectedPaths) {
			Keep(root, item.getParent(), keep);
			String name = item.getFileName().toString();
			// 구형 SVN은 각 폴더마다 .svn이 있음. 별도 작업 사본 루트는 하위 소스까지 유지
			boolean checkout = name.equalsIgnoreCase(".svn") && Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS)
					&& Files.isRegularFile(item.resolve("wc.db"), LinkOption.NOFOLLOW_LINKS);
			if (!item.getParent().equals(root) && (checkout || name.matches("(?i)\\.git|\\.hg|\\.bzr|_darcs"))) {
				projects.add(item.getParent());
			}
		}
		for (Path item : paths) {
			Safe.Check();
			String name = item.getFileName().toString().toLowerCase(Locale.ROOT);
			if (!item.equals(root) && !item.getParent().equals(root) && PROJECT.contains(name)) {
				projects.add(item.getParent());
			}
			// 실행 시 동적으로 읽을 수 있어 lib 하위 JAR은 클래스패스와 관계없이 원래 위치에 유지
			boolean library = item.startsWith(lib) && name.endsWith(".jar") && Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS);
			if (library || runtime.contains(item) || SCM.contains(name) || LICENSE.matcher(name).matches()) {
				Keep(root, item, keep);
			}
		}
		for (Collection<String> pathsToChange : Arrays.asList(p.charset.changes.keySet(), p.eclipse.copies.keySet())) {
			for (String name : pathsToChange) {
				if (Inside(root, root.resolve(name), projects)) {
					throw new IOException("하위 프로젝트와 전환 경로 중복  " + name);
				}
			}
		}
		// 형상관리 경로와 캐시는 내부를 열지 않고 보호 상태만 표시
		for (Path item : protectedPaths) {
			if (!Inside(root, item.getParent(), projects)) {
				String path = root.relativize(item).toString().replace(File.separatorChar, '/');
				entries.put(path, new Entry(Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS), false, false, "형상관리·캐시"));
			}
		}
		Path jarDir = root.resolve(p.jar).getParent(), classes = root.resolve(p.classes);
		// 자식부터 확인해 보호된 파일이 있는 폴더는 삭제를 막고, 미선택 파일이 있으면 기본 체크를 해제
		for (Path item : paths) {
			Safe.Check();
			if (item.equals(root) || Inside(root, item.getParent(), projects)) {
				continue;
			}
			String path = root.relativize(item).toString().replace(File.separatorChar, '/');
			if (UNSAFE.matcher(path).find()) {
				throw new IOException("정리 목록에 표시할 수 없는 파일명입니다. 제어 문자를 확인하세요.");
			}
			String name = item.getFileName().toString().toLowerCase(Locale.ROOT);
			boolean ide = item.startsWith(root.resolve(".settings")) || item.startsWith(root.resolve(".idea"))
					|| item.startsWith(root.resolve(".vscode")) || item.startsWith(root.resolve("nbproject"));
			Entry entry;
			if (projects.contains(item)) {
				entry = new Entry(true, false, false, "하위 프로젝트");
			} else if (Files.isDirectory(item, LinkOption.NOFOLLOW_LINKS)) {
				boolean editable = !keep.contains(item);
				boolean output = item.startsWith(classes) || item.equals(jarDir) || item.startsWith(root.resolve("build-gradle"));
				boolean remove = editable && (output || ide) && !retained.contains(item);
				entry = new Entry(true, editable, remove, !editable ? "폴더 유지" : ide ? "IDE 설정" : output ? "빌드 출력" : "직접 선택");
			} else {
				boolean required = keep.contains(item) || name.endsWith(".java") && p.sources.stream().anyMatch(set -> Included(root, item, set))
						|| inputs.stream().anyMatch(set -> Included(root, item, set));
				entry = Classify(p, path, name, required, ide);
			}
			entries.put(path, entry);
			if (!entry.defaultSelected) {
				retained.add(item.getParent());
				if (!entry.selectable) {
					Keep(root, item, keep);
				}
			}
		}
		return entries;
	}
}
