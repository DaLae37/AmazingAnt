package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.*;
import org.w3c.dom.*;

final class AntAnalyzer {
	private final Project project;
	private final Map<String, String> properties = new HashMap<>();
	private final Map<String, Element> paths = new HashMap<>(), targets = new LinkedHashMap<>();
	private final Map<Element, String> prefixes = new HashMap<>();
	private final Set<String> imported = new HashSet<>(), active = new HashSet<>(), done = new HashSet<>();
	private final List<Element> copies = new ArrayList<>();
	private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]+)}");
	private static final String TASKS = "property path mkdir javac copy jar description";
	private int operations;

	// 의존성을 읽지 못하면 해당 단계에서 중단하되 라이브러리 목록 검사는 계속 진행
	private static final class DependencyError extends IOException {
		private static final long serialVersionUID = 1L;
		final String location, fix;

		DependencyError(String location, Exception cause, String fix) {
			super(Safe.Error(cause), cause);
			this.location = location;
			this.fix = fix;
		}
	}

	private AntAnalyzer(Project project) {
		this.project = project;
		properties.put("basedir", ".");
	}

	static List<Path> Discover(Path directory) throws IOException {
		List<Path> roots = new ArrayList<>();
		Path base = directory.toRealPath();
		Files.walkFileTree(base, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) {
				Safe.Check();
				if (Safe.Skip(dir) || dir.endsWith("build-gradle") || !dir.equals(base) && AntBackup.IsBackup(dir)) {
					return FileVisitResult.SKIP_SUBTREE;
				}
				if (Files.isRegularFile(dir.resolve("build.xml"), LinkOption.NOFOLLOW_LINKS)) {
					roots.add(dir);
				}
				return FileVisitResult.CONTINUE;
			}
		});
		Collections.sort(roots);
		return roots;
	}

	static Project Analyze(Path root, String target) throws IOException {
		return Analyze(root, target, Collections.emptyMap());
	}

	static Project Analyze(Path root, String target, Map<String, String> encodings) throws IOException {
		Project p = new Project(root.toRealPath());
		p.target = target.trim();
		AntAnalyzer analyzer = new AntAnalyzer(p);
		try {
			p.fingerprint = Safe.Snapshot(p.root, null);
			// 공통 XML까지 읽어 Target을 등록한 후 선택한 Target의 depends 순서대로 분석
			analyzer.Parse("build.xml", "", false, 0);
			analyzer.Target(p.target);
			analyzer.Finish();
			try {
				p.eclipse.Scan(p);
			} catch (IOException | IllegalArgumentException e) {
				throw new DependencyError(".classpath", e,
						"파일을 읽을 수 있는지 확인하고 최상위 <classpath>와 각 <classpathentry>의 XML 형식을 수정하세요.");
			}
			p.ide.Scan(p);
			p.factory.Scan(p);
			analyzer.EclipseFiles();
			// Ant가 properties로 읽은 다른 IDE의 설정은 전환 후에도 유지
			p.antFiles.removeIf(name -> name.startsWith("nbproject/") || name.startsWith(".idea/")
					|| name.startsWith(".vscode/") || name.endsWith(".iml"));
			p.charset = SourceEncoding.Scan(p, encodings.getOrDefault(SourceEncoding.Key(p.root), ""));
		} catch (DependencyError e) {
			p.Issue(true, e.location, e.getMessage(), e.fix);
		} catch (IOException | IllegalArgumentException e) {
			p.review.add(Safe.Error(e));
		}
		try {
			Libraries.Scan(p);
		} catch (IOException | IllegalArgumentException e) {
			p.review.add(Safe.Error(e));
		}
		if (p.Analyzed()) {
			GradleGenerator.Generate(p);
		}
		return p;
	}

	private void Limit(int depth) throws IOException {
		Safe.Check();
		if (++operations > 50000 || depth > 64) {
			throw new IOException("XML 참조 깊이 또는 처리 한도 초과");
		}
	}

	private static void Allow(Element element, String names) throws IOException {
		List<String> allowed = Arrays.asList(names.split(" "));
		NamedNodeMap attrs = element.getAttributes();
		for (int i = 0; i < attrs.getLength(); i++) {
			String name = attrs.item(i).getNodeName();
			if (!allowed.contains(name)) {
				throw new IOException("지원하지 않는 속성 " + element.getTagName() + " / " + name);
			}
		}
	}

	private static void Leaf(Element e, String attrs) throws IOException {
		Allow(e, attrs);
		if (!Safe.Children(e).isEmpty()) {
			throw new IOException("지원하지 않는 하위 요소 " + e.getTagName());
		}
	}

	private String Resolve(String text) throws IOException {
		for (int i = 0; i < 32; i++) {
			Matcher matcher = VARIABLE.matcher(text);
			if (!matcher.find()) {
				if (text.contains("$") || text.contains("@{")) {
					throw new IOException("동적 표현식 검토 필요");
				}
				return text;
			}
			StringBuffer result = new StringBuffer();
			do {
				String key = matcher.group(1);
				String value = properties.get(key);
				if (value == null || !"basedir".equals(key) && !"ant.project.name".equals(key) && (key.startsWith("ant.") || key.startsWith("java.")
						|| key.startsWith("sun.") || System.getProperty(key) != null)) {
					throw new IOException("미해결 또는 시스템 변수 " + key);
				}
				matcher.appendReplacement(result, Matcher.quoteReplacement(value));
				if (result.length() > 65536) {
					throw new IOException("변수 확장 제한 초과");
				}
			} while (matcher.find());
			text = matcher.appendTail(result).toString();
		}
		throw new IOException("속성 순환 참조");
	}

	private String Attr(Element element, String name) throws IOException {
		return Resolve(element.getAttribute(name));
	}

	private String PathAttr(Element e, String name) throws IOException {
		return Safe.Relative(Attr(e, name));
	}

	private boolean Flag(Element e, String name, boolean fallback) throws IOException {
		if (!e.hasAttribute(name)) {
			return fallback;
		}
		String value = Attr(e, name).toLowerCase(Locale.ROOT);
		if (value.matches("true|yes|on")) {
			return true;
		}
		if (value.matches("false|no|off")) {
			return false;
		}
		throw new IOException("잘못된 논리값 " + name);
	}

	private void Parse(String file, String prefix, boolean include, int depth) throws IOException {
		Limit(depth);
		if (!imported.add(file)) {
			throw new IOException("중복 또는 순환 import " + file);
		}
		Path xml = Safe.Local(project.root, file);
		Element doc = Safe.Xml(Safe.Read(xml));
		doc.setUserData("file", file, null);
		if (!doc.getTagName().equals("project")) {
			throw new IOException("Ant project 요소 없음");
		}
		if (file.toLowerCase(Locale.ROOT).endsWith(".xml")) {
			project.antFiles.add(file);
		}
		Allow(doc, "basedir name default");
		if (doc.hasAttribute("basedir") && !PathAttr(doc, "basedir").equals(".")) {
			throw new IOException("프로젝트 기준 디렉터리 확인 필요");
		}
		String name = Attr(doc, "name");
		if (depth == 0) {
			if (!name.isEmpty()) {
				project.name = name;
				properties.put("ant.project.name", name);
			}
			if (project.target.isEmpty()) {
				project.target = Attr(doc, "default");
			}
		} else if (include && prefix.isEmpty()) {
			if (name.isEmpty()) {
				throw new IOException("include 이름 확인 필요");
			}
			prefix = name + ".";
		}
		for (Element e : Safe.Children(doc)) {
			Limit(depth);
			String tag = e.getTagName();
			switch (tag) {
				case "import":
				case "include":
					Leaf(e, "file as optional");
					Path next = xml.getParent().resolve(PathAttr(e, "file")).normalize();
					String relative = project.root.relativize(next).toString().replace('\\', '/');
					project.notes.add(tag + "  " + relative);
					if (!Files.exists(next) && Flag(e, "optional", false)) {
						break;
					}
					if (depth > 0 && include) {
						throw new IOException("중첩 include 확인 필요");
					}
					String as = Attr(e, "as");
					Parse(relative, as.isEmpty() ? "" : as + ".", tag.equals("include"), depth + 1);
					break;
				case "target":
					// include는 Target과 depends에 접두어를 붙이고 import는 원래 이름으로도 참조 가능
					String id = (include ? prefix : "") + e.getAttribute("name");
					project.notes.add("Target  " + id + "  depends=" + e.getAttribute("depends"));
					if (targets.put(id, e) != null) {
						throw new IOException("중복 Target " + id);
					}
					if (!include && depth > 0 && !name.isEmpty()) {
						String alias = (prefix.isEmpty() ? name + "." : prefix) + id;
						if (targets.put(alias, e) != null) {
							throw new IOException("중복 Target " + alias);
						}
					}
					prefixes.put(e, include ? prefix : "");
					for (Element task : Safe.Children(e)) {
						if (!Arrays.asList(TASKS.split(" ")).contains(task.getTagName())) {
							project.notes.add("자동 실행 제외 작업  " + id + " / " + task.getTagName());
						}
					}
					break;
				default:
					Task(e);
			}
		}
	}

	// 이미 처리한 Target은 건너뛰고 처리 중인 Target을 다시 참조하면 순환으로 판단
	private void Target(String id) throws IOException {
		Limit(active.size());
		if (done.contains(id)) {
			return;
		}
		Element target = targets.get(id);
		if (target == null || !id.matches("[\\p{L}\\d_.][\\p{L}\\d_.-]*") || !active.add(id)) {
			throw new IOException("Target 누락, 잘못된 이름 또는 순환 참조 " + id);
		}
		Allow(target, "name depends description");
		for (String dependency : target.getAttribute("depends").split(",")) {
			if (!dependency.trim().isEmpty()) {
				Target(prefixes.get(target) + dependency.trim());
			}
		}
		project.notes.add("실행 순서  " + id);
		for (Element task : Safe.Children(target)) {
			// clean의 단순 폴더 삭제는 변환 대상에서 제외. 원본 Target은 임시 사본에서도 실행하지 않음
			if (id.equals("clean") && !id.equals(project.target) && task.getTagName().equals("delete")) {
				Leaf(task, "dir failonerror quiet");
				String dir = PathAttr(task, "dir");
				if (dir.equals(".") || dir.isEmpty()) {
					throw new IOException("clean이 프로젝트 폴더를 삭제하도록 지정되어 있습니다. 삭제 대상을 확인하세요.");
				}
				if (!project.skipAnt) {
					project.warnings.add("clean에 폴더 삭제 작업이 있습니다. Ant 자동 실행과 JAR 비교는 생략합니다."
							+ " 삭제 작업 없이 전환하려면 강제 전환을 선택하세요.");
				}
				project.skipAnt = true;
				project.notes.add("자동 실행 제외  clean / delete  " + dir);
			} else if (project.skipAnt && task.getTagName().equals("echo")) {
				Leaf(task, "message level");
			} else {
				Task(task);
			}
		}
		active.remove(id);
		done.add(id);
	}

	private void Property(String key, String value) throws IOException {
		if (key.isEmpty() || key.startsWith("ant.") || key.startsWith("build.compiler") || key.equals("build.sysclasspath")
				|| key.equals("basedir") || key.equals("user.dir") || key.equals("file.separator")) {
			throw new IOException("빌드 시스템 속성 재정의 검토 필요 " + key);
		}
		// Ant는 같은 이름의 property를 다시 선언해도 처음에 지정한 값을 사용
		properties.putIfAbsent(key, value);
	}

	private void Task(Element e) throws IOException {
		Limit(0);
		String tag = e.getTagName();
		switch (tag) {
			case "description":
				Leaf(e, "");
				break;
			case "property":
				Leaf(e, "file name value location");
				if (e.hasAttribute("file")) {
					Leaf(e, "file");
					String file = PathAttr(e, "file");
					Properties props = new Properties();
					props.load(new ByteArrayInputStream(Safe.Read(Safe.Local(project.root, file))));
					// 업무용 properties까지 지우지 않도록 Ant가 직접 읽는 빌드 설정만 등록
					String name = Paths.get(file).getFileName().toString();
					if ("build.properties".equalsIgnoreCase(name) || "ant.properties".equalsIgnoreCase(name)) {
						project.antFiles.add(file);
					}
					for (String key : props.stringPropertyNames()) {
						Property(key, props.getProperty(key));
					}
					project.notes.add("properties  " + file + "  " + props.size() + "개");
				} else {
					if (e.hasAttribute("location") == e.hasAttribute("value")) {
						throw new IOException("property 값 확인 필요");
					}
					String key = e.getAttribute("name");
					String value = e.hasAttribute("location") ? PathAttr(e, "location") : Attr(e, "value");
					Property(key, value);
					project.notes.add("property  " + key);
				}
				break;
			case "path":
				Allow(e, "id path refid location");
				if (paths.put(e.getAttribute("id"), e) != null) {
					throw new IOException("중복 path id");
				}
				break;
			case "mkdir":
				Leaf(e, "dir");
				PathAttr(e, "dir");
				break;
			case "javac":
				Compile(e);
				break;
			case "copy":
				Allow(e, "todir file");
				PathAttr(e, "todir");
				copies.add(e);
				break;
			case "jar":
				Jar(e);
				break;
			default:
				throw new IOException("위험 또는 미지원 Task로 자동 실행 차단  " + tag
						+ "  → 배포, 삭제, 외부 호출이 없는 JAR 전용 Target을 설정하고 다시 분석하세요.");
		}
	}

	private void PatternList(List<String> patterns, String values) throws IOException {
		for (String s : values.split("[,\\s]+")) {
			if (!s.isEmpty()) {
				String glob = s.replace('\\', '/');
				if (glob.startsWith("/") || glob.contains("..") || glob.contains(":")) {
					throw new IOException("파일 패턴 범위 오류");
				}
				patterns.add(glob.endsWith("/") ? glob + "**" : glob);
			}
		}
	}

	private void Patterns(Element element, Project.Files files) throws IOException {
		PatternList(files.includes, Attr(element, "includes"));
		PatternList(files.excludes, Attr(element, "excludes"));
		for (Element child : Safe.Children(element)) {
			String tag = child.getTagName();
			if (tag.equals("include") || tag.equals("exclude")) {
				Leaf(child, "name");
				PatternList(tag.equals("include") ? files.includes : files.excludes, Attr(child, "name"));
			} else if (element.getTagName().equals("fileset")) {
				throw new IOException("미지원 fileset 요소 " + tag);
			}
		}
	}

	private Project.Files FileSet(Element e) throws IOException {
		if (!e.getTagName().equals("fileset")) {
			throw new IOException("지원하지 않는 fileset " + e.getTagName());
		}
		Allow(e, "dir includes excludes");
		Project.Files files = new Project.Files(PathAttr(e, "dir"));
		Patterns(e, files);
		return files;
	}

	static boolean Match(List<String> patterns, String path) {
		for (String glob : patterns) {
			StringBuilder regex = new StringBuilder();
			for (int i = 0; i < glob.length(); i++) {
				char c = glob.charAt(i);
				// **/는 하위 디렉터리 없이 바로 파일명이 오는 경우도 포함
				if (glob.startsWith("**/", i)) {
					regex.append("(?:.*/)?");
					i += 2;
				} else if (glob.startsWith("**", i)) {
					regex.append(".*");
					i++;
				} else {
					regex.append(c == '*' ? "[^/]*" : c == '?' ? "[^/]" : Pattern.quote(String.valueOf(c)));
				}
			}
			if (regex.length() > 1024) {
				throw new IllegalArgumentException("복잡한 파일 패턴");
			}
			if (path.matches(regex.toString())) {
				return true;
			}
		}
		return false;
	}

	private void AddJar(String file) throws IOException {
		String path = Safe.Relative(file);
		if (!path.toLowerCase(Locale.ROOT).endsWith(".jar")) {
			throw new IOException("JAR 외 클래스패스 검토 필요 " + path);
		}
		project.classpath.add(path);
	}

	private void Classpath(Element e, int depth) throws IOException {
		Limit(depth);
		if (!e.getTagName().equals("javac")) {
			Allow(e, "id refid path location");
		}
		String ref = Attr(e, depth == 0 ? "classpathref" : "refid");
		if (!ref.isEmpty()) {
			if (!paths.containsKey(ref)) {
				throw new IOException("classpath 참조 누락 " + ref);
			}
			Classpath(paths.get(ref), depth + 1);
		}
		if (e.hasAttribute("location")) {
			AddJar(Attr(e, "location"));
		}
		String value = Attr(e, depth == 0 ? "classpath" : "path");
		if (value.matches(".*[a-zA-Z]:[/\\\\].*")) {
			throw new IOException("절대 클래스패스 검토 필요");
		}
		for (String item : value.split("[;:]")) {
			if (!item.isEmpty()) {
				AddJar(item);
			}
		}
		for (Element child : Safe.Children(e)) {
			String tag = child.getTagName();
			if (depth == 0 && !tag.equals("classpath")) {
				continue;
			}
			if (tag.equals("classpath") || tag.equals("path") || tag.equals("pathelement")) {
				Classpath(child, depth + 1);
			} else {
				Project.Files set = FileSet(child);
				Path dir = Safe.Local(project.root, set.dir);
				if (!Files.isDirectory(dir)) {
					throw new IOException("라이브러리 디렉터리 누락 " + set.dir);
				}
				List<Path> paths = Safe.Paths(dir, null);
				Collections.sort(paths);
				for (Path path : paths) {
					if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
						continue;
					}
					String relative = dir.relativize(path).toString().replace('\\', '/');
					if ((set.includes.isEmpty() || Match(set.includes, relative)) && !Match(set.excludes, relative)) {
						AddJar(project.root.relativize(path).toString());
					}
				}
			}
		}
	}

	private void Compile(Element e) throws IOException {
		if (!project.classes.isEmpty()) {
			throw new IOException("다중 javac 검토 필요");
		}
		Allow(e, "srcdir destdir encoding source target release debug debuglevel deprecation nowarn includeantruntime fork classpath classpathref includes excludes");
		project.classes = PathAttr(e, "destdir");
		project.encoding = Attr(e, "encoding");
		// import한 XML에 다른 Target의 javac가 있어도 선택한 작업만 변경
		Element doc = e.getOwnerDocument().getDocumentElement();
		project.compileFile = (String)doc.getUserData("file");
		NodeList tasks = doc.getElementsByTagName("javac");
		for (int i = 0; i < tasks.getLength(); i++) {
			if (tasks.item(i) == e) {
				project.compileIndex = i;
				break;
			}
		}
		project.source = Attr(e, "source");
		project.level = Attr(e, "target");
		project.release = Attr(e, "release");
		project.debug = Flag(e, "debug", false);
		project.debugLevel = Attr(e, "debuglevel");
		project.deprecation = Flag(e, "deprecation", false);
		project.nowarn = Flag(e, "nowarn", false);
		project.fork = Flag(e, "fork", false);
		if (project.fork) {
			project.notes.add("javac fork 사용");
		}
		if (Flag(e, "includeantruntime", true)) {
			project.notes.add("Ant 런타임은 Gradle 의존성에서 제외. 명시한 클래스패스만 확인 가능");
		}
		try {
			Classpath(e, 0);
		} catch (IOException | IllegalArgumentException ex) {
			throw new DependencyError(project.compileFile + "  ·  javac  ·  classpath", ex,
					"classpathref와 <path id>가 일치하는지 확인하세요. JAR은 프로젝트 상대 경로로 지정하고 fileset의 dir에 실제 폴더를 지정하세요.");
		}
		List<String> dirs = new ArrayList<>();
		if (e.hasAttribute("srcdir")) {
			dirs.addAll(Arrays.asList(Attr(e, "srcdir").split("[;:]")));
		}
		for (Element child : Safe.Children(e)) {
			switch (child.getTagName()) {
				case "src":
					Leaf(child, "path");
					dirs.add(Attr(child, "path"));
					break;
				case "include":
				case "exclude":
				case "classpath":
					break;
				case "compilerarg":
					Leaf(child, "value line");
					String value = Attr(child, child.hasAttribute("value") ? "value" : "line");
					// 컴파일러 인수로 클래스패스나 출력 경로를 변경할 수 있어 확인된 옵션만 허용
					for (String arg : value.trim().split("\\s+")) {
						if (!arg.matches("-parameters|-Xlint(:[a-zA-Z0-9,\\-]+)?|-Werror|-proc:none|-g(:[a-z,]+)?|-nowarn|-deprecation|--enable-preview")) {
							throw new IOException("컴파일러 인수 검토 필요");
						}
						project.args.add(arg);
					}
					break;
				default:
					throw new IOException("javac 하위 작업 검토 필요 " + child.getTagName());
			}
		}
		for (String dir : dirs) {
			Project.Files source = new Project.Files(Safe.Relative(dir));
			Patterns(e, source);
			project.sources.add(source);
		}
	}

	private void Manifest(Element e) throws IOException {
		Allow(e, "");
		for (Element attr : Safe.Children(e)) {
			if (!attr.getTagName().equals("attribute")) {
				throw new IOException("Manifest 섹션 수동 검토 필요");
			}
			Leaf(attr, "name value");
			String key = Attr(attr, "name"), value = Attr(attr, "value");
			if (!Safe.Redact(key + "=" + value).equals(key + "=" + value) || value.contains("\n") || value.contains("\r")) {
				throw new IOException("Manifest 민감정보 또는 개행 검토 필요");
			}
			project.manifest.put(key, value);
		}
	}

	private void Jar(Element e) throws IOException {
		if (!project.jar.isEmpty()) {
			throw new IOException("다중 JAR 검토 필요");
		}
		Allow(e, "destfile jarfile basedir manifest includes excludes compress");
		project.jar = PathAttr(e, e.hasAttribute("destfile") ? "destfile" : "jarfile");
		project.compress = Flag(e, "compress", true);
		if (e.hasAttribute("basedir")) {
			Project.Files files = new Project.Files(PathAttr(e, "basedir"));
			Patterns(e, files);
			project.contents.add(files);
		}
		if (e.hasAttribute("manifest")) {
			String file = PathAttr(e, "manifest");
			java.util.jar.Manifest mf = new java.util.jar.Manifest(new ByteArrayInputStream(Safe.Read(Safe.Local(project.root, file))));
			if (!mf.getEntries().isEmpty()) {
				throw new IOException("Manifest 섹션 검토 필요");
			}
			mf.getMainAttributes().forEach((k, v) -> project.manifest.put(k.toString(), v.toString()));
		}
		for (Element child : Safe.Children(e)) {
			switch (child.getTagName()) {
				case "manifest":
					Manifest(child);
					break;
				case "include":
				case "exclude":
					break;
				default:
					project.contents.add(FileSet(child));
			}
		}
	}

	private boolean Shared(String file) throws IOException {
		Path path = Paths.get(file);
		for (Path dir = path.getParent(); dir != null; dir = dir.getParent()) {
			if (Safe.Skip(dir) || Files.exists(Safe.Local(project.root, dir + "/build.xml"))) {
				return true;
			}
		}
		for (Project.Files source : project.sources) {
			if (path.startsWith(source.dir) && !file.endsWith(".launch")) {
				return true;
			}
		}
		List<Project.Files> sets = new ArrayList<>(project.resources);
		sets.addAll(project.contents);
		for (Project.Files set : sets) {
			Path base = Paths.get(set.dir);
			if (!set.dir.equals(".") && !path.startsWith(base)) {
				continue;
			}
			String relative = set.dir.equals(".") ? file : base.relativize(path).toString().replace('\\', '/');
			if ((set.includes.isEmpty() || Match(set.includes, relative)) && !Match(set.excludes, relative)) {
				return true;
			}
		}
		return false;
	}

	// 하위 프로젝트와 형상관리 경로를 제외하고 현재 프로젝트의 공유 실행 설정만 수집
	private Set<String> Launches() throws IOException {
		Set<String> files = new TreeSet<>();
		Files.walkFileTree(project.root, new SimpleFileVisitor<Path>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) {
				Safe.Check();
				if (!dir.equals(project.root)) {
					if (Safe.Skip(dir) || dir.endsWith("build-gradle")) {
						return FileVisitResult.SKIP_SUBTREE;
					}
					for (String file : Arrays.asList(".project", "build.xml", "pom.xml", "settings.gradle", "settings.gradle.kts",
							"build.gradle", "build.gradle.kts")) {
						if (Files.isRegularFile(dir.resolve(file), LinkOption.NOFOLLOW_LINKS)) {
							return FileVisitResult.SKIP_SUBTREE;
						}
					}
				}
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
				Safe.Check();
				if (file.getFileName().toString().endsWith(".launch")) {
					String name = project.root.relativize(file).toString().replace(File.separatorChar, '/');
					if (!attr.isRegularFile() || !Safe.Local(project.root, name).equals(file) || files.size() >= 1000) {
						throw new IOException("Eclipse 실행 설정 경로 또는 파일 수 확인 필요");
					}
					files.add(name);
				}
				return FileVisitResult.CONTINUE;
			}
		});
		return files;
	}

	// .settings 아래에 .svn 등이 있으면 해당 경로와 상위 폴더를 유지하고 나머지만 전환
	private void EclipseFiles() throws IOException {
		Set<String> settings = new LinkedHashSet<>(Arrays.asList(".classpath", ".project", ".settings", ".factorypath"));
		for (String file : Launches()) {
			try {
				project.launch.Scan(project, file);
				if (!file.startsWith(".settings/")) {
					settings.add(file);
				}
			} catch (IOException e) {
				project.Issue(true, file, Safe.Error(e),
						"Eclipse의 Run Configurations에서 이 실행 설정의 프로젝트, 메인 클래스와 실행 인수를 확인하세요.");
			}
		}
		for (String name : settings) {
			Path path = Safe.Local(project.root, name);
			if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
				continue;
			}
			boolean directory = name.equals(".settings");
			if (directory ? !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) : !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
				throw new IOException("Eclipse 설정 형식 확인 필요  " + name);
			}
			List<Path> protectedPaths = new ArrayList<>();
			List<Path> items = Safe.Paths(path, protectedPaths);
			Set<Path> keep = new HashSet<>();
			for (Path entry : protectedPaths) {
				project.notes.add("형상관리 정보 또는 캐시 유지  " + project.root.relativize(entry).toString().replace(File.separatorChar, '/'));
				for (Path dir = entry.getParent(); dir.startsWith(path); dir = dir.getParent()) {
					keep.add(dir);
				}
			}
			for (Path item : items) {
				Safe.Check();
				String file = project.root.relativize(item).toString().replace(File.separatorChar, '/');
				// 실제 컴파일 입력이나 JAR 리소스를 설정 파일로 잘못 삭제하지 않도록 확인
				if (!Safe.Local(project.root, file).equals(item) || project.classpath.contains(file)
						|| project.factory.jars.contains(file) || project.antFiles.contains(file) || Shared(file)) {
					throw new IOException("Eclipse 설정과 빌드 입력 중복  " + file + "  빌드에 필요한 파일을 설정 경로와 분리한 후 재분석하세요.");
				}
				if (!keep.contains(item) && (item.equals(path) || keep.contains(item.getParent()))) {
					project.eclipseFiles.add(file);
				}
			}
		}
	}

	private void Finish() throws IOException {
		if (project.name.isEmpty() || !project.name.matches("[^/\\\\:*?\"<>|\\p{Cntrl}]+")) {
			throw new IOException("Gradle 프로젝트명 검토 필요");
		}
		if (project.sources.isEmpty() || project.classes.equals(".") || !project.jar.toLowerCase(Locale.ROOT).endsWith(".jar")) {
			throw new IOException("javac, 독립된 클래스 디렉터리와 일반 JAR 출력 확인 필요");
		}
		if (project.jar.startsWith(project.classes + "/") || project.classpath.contains(project.jar)) {
			throw new IOException("JAR 입력과 출력 경로 중첩");
		}
		if (!Safe.Redact(project.manifest.toString()).equals(project.manifest.toString())) {
			throw new IOException("Manifest 민감정보 확인 필요");
		}
		for (Project.Files source : project.sources) {
			if (!Files.isDirectory(Safe.Local(project.root, source.dir)) || source.dir.equals(".")
					|| Paths.get(source.dir).startsWith("build-gradle")
					|| Paths.get(source.dir).startsWith(project.classes) || Paths.get(project.classes).startsWith(source.dir)) {
				throw new IOException("소스 디렉터리 누락 또는 출력 경로 중첩 " + source.dir);
			}
		}
		// javac 출력 경로를 기준으로 복사 위치를 구해야 JAR 내부의 리소스 경로가 유지됨
		for (Element copy : copies) {
			String dest = PathAttr(copy, "todir");
			if (!Paths.get(dest).startsWith(project.classes)) {
				throw new IOException("클래스 출력 외부로 복사 " + dest);
			}
			String into = Paths.get(project.classes).relativize(Paths.get(dest)).toString().replace('\\', '/');
			List<Project.Files> sets = new ArrayList<>();
			if (copy.hasAttribute("file")) {
				Path file = Paths.get(PathAttr(copy, "file"));
				Project.Files set = new Project.Files(file.getParent() == null ? "." : file.getParent().toString());
				set.includes.add(file.getFileName().toString());
				sets.add(set);
			}
			for (Element fs : Safe.Children(copy)) {
				sets.add(FileSet(fs));
			}
			for (Project.Files set : sets) {
				set.into = into;
				project.resources.add(set);
			}
		}
		if (project.contents.stream().noneMatch(f -> f.dir.equals(project.classes))) {
			throw new IOException("JAR에 javac 출력 디렉터리 없음");
		}
		// 소스, 리소스 또는 하위 프로젝트에서도 사용하는 설정은 전환 후에도 유지
		for (Iterator<String> files = project.antFiles.iterator(); files.hasNext();) {
			String file = files.next();
			if (Shared(file)) {
				if (file.equals("build.xml")) {
					throw new IOException("build.xml이 JAR 리소스에 포함되어 수동 전환 필요");
				}
				project.notes.add("공용 설정 유지  " + file);
				files.remove();
			}
		}
		for (String path : Arrays.asList(project.classes, project.jar)) {
			if (Paths.get(path).startsWith("build-gradle")) {
				throw new IOException("Gradle 출력 경로 중첩");
			}
		}
	}
}
