package com.dalae37.amazingant;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import javax.tools.ToolProvider;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.*;
import java.io.*;

public final class IntegrationChecks {
	static void Check(boolean ok, Object detail) {
		if (!ok) {
			throw new AssertionError(detail);
		}
	}

	static Project.Options Options() {
		Project.Options options = new Project.Options();
		options.ant = options.gradle = System.getProperty("gradle.home");
		return options;
	}

	static void Verify(Project project, Project.Options options) {
		List<String> warnings = new ArrayList<>();
		new Builds(options, line -> {
			if (line.startsWith("임시 디렉터리 정리 확인 필요")) {
				warnings.add(line);
			}
		}).Verify(project);
		Check(warnings.isEmpty(), warnings);
		if (!project.verified) {
			System.out.println(project.antLog + "\n" + project.gradleLog);
		}
		Check(project.verified, project.name + " " + project.reason + " " + project.review + "\n"
				+ (project.result == null ? "" : project.result.Summary()));
		System.out.println(project.name + "  " + project.ant + " / " + project.gradle + " / " + project.Status()
				+ "  " + project.result.classpath);
	}

	static void Distribution() {
		boolean full = BundledTools.INCLUDED;
		String expected = System.getProperty("amazingant.expectedBundled");
		Check(expected == null || Boolean.parseBoolean(expected) == full, "배포판 구분");
		for (String version : Arrays.asList("8.14.9", "9.9.3")) {
			Check((BundledTools.class.getResource("/tools/gradle-" + version + "-bin.zip") != null) == full, version);
		}
		System.out.println(full ? "Ant·Gradle 내장판" : "Ant·Gradle 비내장판");
	}

	private static void JarInputs(Path root) throws Exception {
		Fixtures.SourceJar(root);
		// 원본 bin에 남아 있는 파일은 새로 컴파일한 결과에 포함되면 안 됨
		Path old = UnitChecks.Write(root.resolve("bin/Old.class"), "old");
		String original = Safe.Snapshot(root, null);
		Project p = AntAnalyzer.Analyze(root, "jar");
		Verify(p, Options());
		Check(!p.skipped && original.equals(Safe.Snapshot(root, null)), "클래스와 소스 검증 중 원본 변경");
		Check(p.result.files.stream().noneMatch(line -> line.contains("Old.class")), "이전 컴파일 결과 포함");
		for (String name : Arrays.asList("Version.class", "Version.java", "demo/Helper.class", "demo/Helper.java")) {
			Check(p.result.files.stream().anyMatch(line -> line.contains("  " + name + "  ")), p.result.Summary());
		}

		// 체크아웃 직후 bin이 없는 경우에도 임시 사본에서만 출력 폴더를 생성
		Files.delete(old);
		Files.delete(old.getParent());
		// 같은 패키지에서 클래스와 소스의 제외 대상이 서로 다른 경우도 확인
		Path xml = root.resolve("build.xml");
		String value = new String(Safe.Read(xml), StandardCharsets.UTF_8);
		UnitChecks.Write(xml, value.replace("<jar destfile=\"jar/app.jar\">", "<jar destfile=\"jar/app.jar\" basedir=\"bin\" excludes=\"demo/**\">")
				.replace("<fileset dir=\"${classes.dir}\" includes=\"**/*.class\"/>", "")
				.replace("<fileset dir=\"src\">", "<fileset dir=\"src\" excludes=\"Version.java\">"));
		Project filtered = AntAnalyzer.Analyze(root, "jar");
		Verify(filtered, Options());
		Check(!filtered.skipped && !Files.exists(root.resolve("bin")), "원본에 컴파일 출력 폴더 생성");
		System.out.println("mkdir 없는 Ant 빌드, 기존 bin 정리 및 원본 보존, bin 없는 프로젝트 검증 통과");
		Apply.Run(filtered, true, false);
		Check("적용 완료".equals(filtered.applied), filtered.ApplyDetail());
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Run(false, root, filtered);
		}
		Archive jar = Archive.Read(root.resolve("build-gradle/libs/app.jar"), false);
		Check(jar.files.keySet().equals(new HashSet<>(Arrays.asList("META-INF/MANIFEST.MF", "Version.class", "demo/Helper.java"))), jar.order);
		Check("Version".equals(jar.manifest.get("main-class")) && "runtime.jar".equals(jar.manifest.get("class-path")), jar.manifest);
		System.out.println("클래스와 Java 소스의 개별 포함·제외, 전환 후 빌드 및 Manifest 확인 통과");
	}

	private static void Batch(List<Project> projects) {
		List<String> log = new ArrayList<>();
		Project.Options options = Options();
		if (BundledTools.INCLUDED) {
			// 내장판은 외부 경로가 남아 있어도 내장 도구로만 빌드
			options.ant = options.gradle = projects.get(0).root.resolve("missing-tools").toString();
		}
		try (Builds builds = new Builds(options, log::add)) {
			for (Project p : projects) {
				builds.Verify(p, null);
				Check(p.verified && p.ant.equals("성공") && p.gradle.equals("성공") && !p.skipped,
						p.name + "  " + p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
				System.out.println(p.name + "  " + p.ant + " / " + p.gradle + " / " + p.Status() + "  " + p.result.classpath);
			}
		}
		Check(log.stream().filter(s -> s.startsWith("내장 빌드 도구 준비")).count() == (BundledTools.INCLUDED ? 1 : 0)
				&& log.stream().noneMatch(s -> s.contains("정리 확인 필요")), "배포판별 일괄 빌드 및 정리");
		Check(log.stream().filter(s -> s.startsWith("Ant 설치 경로") || s.startsWith("Gradle 설치 경로")).count()
				== (BundledTools.INCLUDED ? 0 : 2L * projects.size()), "외부 도구 사용 여부");
	}

	private static void BackupChecks(Path parent, List<Project> projects) throws Exception {
		for (Project p : projects) {
			Apply.Run(p, true, false);
			Path backup = parent.resolve(p.root.getFileName() + "_ant");
			Check(p.root.equals(p.appliedPath) && backup.equals(p.backupPath) && "적용 완료".equals(p.applied), p.ApplyDetail());
			Check(!Files.exists(backup.resolve(".git")) && p.fingerprint.equals(Safe.Snapshot(backup, null))
					&& p.script.equals(new String(Safe.Read(p.root.resolve("build.gradle")), StandardCharsets.UTF_8))
					&& p.settings.equals(new String(Safe.Read(p.root.resolve("settings.gradle")), StandardCharsets.UTF_8)),
					"백업 및 전환 결과 확인");
			for (String file : p.antFiles) {
				Check(!Files.exists(p.root.resolve(file)) && Files.isRegularFile(backup.resolve(file)), file);
			}
		}
		Check(AntAnalyzer.Discover(parent).isEmpty(), "상위 폴더 재분석 시 백업 제외");
		// 실제 백업의 Ant 빌드와 전환된 기존 폴더의 Gradle 빌드를 비교
		Project project = projects.get(0);
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Run(true, project.backupPath, project);
			builds.Run(false, project.root, project);
		}
		Comparison.Result result = Comparison.Compare(project.backupPath.resolve(project.jar),
				project.root.resolve("build-gradle/libs/hello.jar"));
		Check(result.Success(false), result.Summary());
		System.out.println("일괄 전환, 백업의 Ant 빌드와 현재 폴더의 Gradle 빌드 및 JAR 비교 통과");
	}

	private static void Dependencies(Path root, Path scratch) throws Exception {
		Path source = UnitChecks.Write(scratch.resolve("Tool.java"), "public class Tool { public static int n() { return 7; } }");
		Check(ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", scratch.toString(), source.toString()) == 0, "의존성 준비");
		UnitChecks.Jar(root.resolve("lib/tools-1.jar"), Collections.singletonMap("Tool.class", Files.readAllBytes(scratch.resolve("Tool.class"))), false);
		UnitChecks.Library(root.resolve("lib/extra-1.jar"), "1");
		UnitChecks.Library(root.resolve("lib/skip-1.jar"), "1");
		UnitChecks.Write(root.resolve("src/Use.java"), "class Use { int n = Tool.n(); }");
		Path xml = root.resolve("config/compile.xml");
		String value = new String(Safe.Read(xml), StandardCharsets.UTF_8);
		UnitChecks.Write(xml, value.replace("<target", "<path id='deps'><fileset dir='lib' includes='**/*.jar'><exclude name='skip*'/></fileset></path><target")
				.replace("<javac ", "<javac classpathref='deps' "));
	}

	private static void CleanProjectChecks(Path parent) throws Exception {
		Path root = parent.resolve("app");
		Fixtures.Create(root, parent.resolve("unused"));
		Dependencies(root, parent.resolve("compiler"));
		Path compile = root.resolve("config/compile.xml"), build = root.resolve("build.xml");
		UnitChecks.Write(compile, new String(Safe.Read(compile), StandardCharsets.UTF_8)
				.replace("<javac ", "<javac excludes='**/Unused.java' "));
		UnitChecks.Write(build, new String(Safe.Read(build), StandardCharsets.UTF_8)
				.replace("<manifest>", "<fileset dir='resources' includes='**/*.xml' excludes='**/other.xml'/>"
						+ "<manifest><attribute name='Class-Path' value='runtime.jar'/>"));
		UnitChecks.Write(root.resolve("src/demo/Unused.java"), "컴파일 제외");
		UnitChecks.Write(root.resolve("resources/app/data.xml"), "<data/>");
		UnitChecks.Write(root.resolve("resources/app/other.xml"), "<other/>");
		UnitChecks.Library(root.resolve("libs/unused.jar"), "1");
		UnitChecks.Write(root.resolve("logs/old.log"), "old");
		UnitChecks.Write(root.resolve("docs/guide.txt"), "guide");
		UnitChecks.Write(root.resolve("keep.tmp"), "keep");
		UnitChecks.Write(root.resolve("Thumbs.db"), "cache");
		Files.createDirectories(root.resolve("empty/sub"));
		Path head = UnitChecks.Write(root.resolve(".git/HEAD"), "ref: refs/heads/main\n");
		String hash = Safe.Hash(head);
		Project.Options options = Options();
		options.clean = true;
		try (Builds builds = new Builds(options, s -> {})) {
			// 전환 전 생성한 Ant 결과물은 백업에만 남기고 적용 후 Gradle 재빌드 결과와 비교
			builds.Run(true, root, AntAnalyzer.Analyze(root, ""));
			String before = Safe.Snapshot(root, null);
			Project p = AntAnalyzer.Analyze(root, "");
			// lib에 보관하더라도 Ant에서 제외한 JAR은 컴파일 클래스패스에 추가하지 않음
			Check(!p.classpath.contains("lib/skip-1.jar") && !p.script.contains("lib/skip-1.jar"), p.script);
			p.script += "\nif (!file('lib/skip-1.jar').isFile()) throw new GradleException('Clean Project')\n"
					+ "println 'CLEAN_FILES=' + file('docs/guide.txt').isFile() + ',' + file('Thumbs.db').isFile()\n";
			builds.Verify(p, null);
			Check(p.verified && p.clean != null && p.gradleLog.contains("CLEAN_FILES=true,false") && before.equals(Safe.Snapshot(root, null)),
					p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			List<String> keep = Arrays.asList("src/demo/Hello.java", "src/Use.java", "src/demo/Unused.java",
					"resources/message.txt", "resources/private.txt", "resources/app/data.xml", "resources/app/other.xml",
					"lib/tools-1.jar", "lib/extra-1.jar", "lib/skip-1.jar", "libs/unused.jar", "logs/old.log");
			List<String> removed = Arrays.asList("build.xml", "build/classes/demo/Hello.class", "dist/hello.jar");
			Check(p.clean.files.containsAll(removed) && !p.clean.files.contains("keep.tmp") && p.clean.files.contains("Thumbs.db") && Collections.disjoint(p.clean.files, keep)
					&& !p.clean.directories.contains("empty/sub") && !p.clean.files.contains("docs/guide.txt"), p.clean.selected);

			// 기본 삭제할 임시 파일은 남기고 문서 폴더를 선택. 검증 사본에서 실제로 바뀐 항목을 빌드 로그로 확인
			Set<String> selected = new LinkedHashSet<>(p.clean.selected);
			selected.remove("Thumbs.db");
			Collections.addAll(selected, "docs", "docs/guide.txt");
			Check(builds.Reverify(p, selected) && p.verified && p.clean.selected.equals(selected)
					&& p.gradleLog.contains("CLEAN_FILES=false,true") && before.equals(Safe.Snapshot(root, null)),
					p.reason + "\n" + p.gradleLog);
			Apply.Run(p, false, false, true);
			Check(root.equals(p.appliedPath) && before.equals(Safe.Snapshot(p.backupPath, null))
					&& hash.equals(Safe.Hash(head)), p.ApplyDetail());
			for (String file : removed) {
				Check(Files.notExists(root.resolve(file)) && Files.isRegularFile(p.backupPath.resolve(file)), file);
			}
			Check(Files.notExists(root.resolve("docs")) && Files.isRegularFile(p.backupPath.resolve("docs/guide.txt"))
					&& Files.isDirectory(root.resolve("empty/sub")) && Files.isRegularFile(root.resolve("keep.tmp"))
					&& Files.isRegularFile(root.resolve("Thumbs.db")), p.ApplyDetail());
			for (String file : keep) {
				Check(Safe.Hash(root.resolve(file)).equals(Safe.Hash(p.backupPath.resolve(file))), file);
			}
			builds.Run(false, root, p);
			Path jar = root.resolve("build-gradle/libs/hello.jar");
			Comparison.Result result = Comparison.Compare(p.backupPath.resolve(p.jar), jar);
			Check(result.Success(false) && Archive.Read(jar, false).files.keySet().containsAll(
					Arrays.asList("Use.class", "config/message.txt", "app/data.xml")), result.Summary());
			CleanFailure(parent.resolve("failure"), builds);
			CleanRuntimeChecks.Run(parent.resolve("runtime"), builds);
		}
		System.out.println("Clean Project 선택 변경 및 재검증, 실패 시 적용 차단, lib 보호, 백업과 전환 후 재빌드 및 JAR 비교 통과");
	}

	// 기본 선택으로는 빌드되지만 사용자가 추가 선택한 파일이 없으면 빌드에 실패하는 경우
	private static void CleanFailure(Path root, Builds builds) throws Exception {
		Fixtures.SourceJar(root);
		UnitChecks.Write(root.resolve("manual.txt"), "required");
		String before = Safe.Snapshot(root, null);
		Project p = AntAnalyzer.Analyze(root, "");
		// 정리 목록을 만들기 전 Ant가 실패해도 일반 강제 전환으로 우회할 수 없음
		p.target = "missing-ant-target";
		builds.Verify(p, null);
		Check(p.ant.equals("실패") && !p.Forceable() && !p.Ready(), p.reason);
		Apply.Force(p);
		Check(p.appliedPath == null && p.backupPath == null && before.equals(Safe.Snapshot(root, null)), p.ApplyDetail());
		Path report = root.resolveSibling("failed-clean.json");
		Report.Save(report, Collections.singletonList(p));
		Check(new String(Safe.Read(report), StandardCharsets.UTF_8).contains("\"Clean Project\":true"), "정리 모드 실패 보고서");
		p.target = "jar";
		p.script += "\nif (!file('manual.txt').exists()) throw new GradleException('MISSING_MANUAL')\n";
		builds.Verify(p, null);
		Check(p.verified && !p.clean.selected.contains("manual.txt"), p.reason + "\n" + p.gradleLog);
		Set<String> selected = new LinkedHashSet<>(p.clean.selected);
		selected.add("manual.txt");
		Check(!builds.Reverify(p, selected) && p.gradleLog.contains("MISSING_MANUAL") && !p.Ready() && !p.Forceable(),
				p.reason + "\n" + p.gradleLog);
		Apply.Run(p, false, false, true);
		Check(p.appliedPath == null && p.backupPath == null && before.equals(Safe.Snapshot(root, null)), p.ApplyDetail());
	}

	private static void EclipseAnalysis(Path parent, Path external) throws Exception {
		Path root = parent.resolve("check"), file = root.resolve(".classpath");
		Fixtures.SourceJar(root);
		UnitChecks.Write(parent.resolve("shared/broken.jar"), "broken");
		UnitChecks.Library(parent.resolve(".git/protected.jar"), "1");
		UnitChecks.Jar(parent.resolve("shared/processor.jar"),
				Collections.singletonMap("META-INF/services/javax.annotation.processing.Processor", new byte[]{1}), false);
		UnitChecks.Write(file, "<classpath><classpathentry kind='lib' path='../shared/missing.jar'/></classpath>");
		Project missing = AntAnalyzer.Analyze(root, "");
		Check(missing.Analyzed() && missing.warnings.toString().contains("missing.jar") && missing.classpath.isEmpty(), missing.Summary());
		for (String name : Arrays.asList("../shared/broken.jar", "../.git/protected.jar", "../shared/processor.jar",
				"../shared/../shared/support.jar", "//server/share/support.jar", "file:///shared/support.jar")) {
			UnitChecks.Write(file, "<classpath><classpathentry kind='lib' path='" + name + "'/></classpath>");
			Project p = AntAnalyzer.Analyze(root, "");
			Check(!p.Analyzed() && p.script.isEmpty(), name + " 확인 필요");
		}
		UnitChecks.Write(file, "<!DOCTYPE classpath><classpath/>");
		Check(!AntAnalyzer.Analyze(root, "").Analyzed(), ".classpath DOCTYPE 차단");
		UnitChecks.Write(parent.resolve("shared/.project"), "<projectDescription><name>shared</name></projectDescription>");
		UnitChecks.Write(file, "<classpath><classpathentry kind='lib' path='/shared/support.jar'/></classpath>");
		Project workspace = AntAnalyzer.Analyze(root, "");
		Check(workspace.Analyzed() && workspace.eclipse.copies.equals(Collections.singletonMap("lib/support.jar", external)),
				workspace.Summary());
		UnitChecks.Library(parent.resolve("other/support.jar"), "2");
		UnitChecks.Write(file, "<classpath><classpathentry kind='lib' path='../shared/support.jar'/>"
				+ "<classpathentry kind='lib' path='../other/support.jar'/></classpath>");
		Check(!AntAnalyzer.Analyze(root, "").Analyzed(), "서로 다른 외부 JAR 이름 충돌");

		// 같은 이름의 JAR이 이미 있으면 해시가 일치하는 경우에만 그대로 사용
		UnitChecks.Write(file, "<classpath><classpathentry kind='lib' path='../shared/support.jar'/></classpath>");
		Path local = UnitChecks.Library(root.resolve("lib/support.jar"), "1");
		String hash = Safe.Hash(local);
		Check(!AntAnalyzer.Analyze(root, "").Analyzed() && hash.equals(Safe.Hash(local)), "기존 동명 JAR 충돌");
		Files.delete(local);
		Files.copy(external, local);
		Project reuse = AntAnalyzer.Analyze(root, "");
		Check(reuse.Analyzed() && reuse.eclipse.copies.isEmpty() && reuse.classpath.equals(Collections.singleton("lib/support.jar")),
				reuse.Summary());
	}

	// Ant 클래스패스가 비어 있고 인코딩 변환도 없는 프로젝트에서 Eclipse JAR만으로 컴파일
	private static void EclipseOnly(Path parent) throws Exception {
		Path root = parent.resolve("empty"), build = root.resolve("build.xml");
		Fixtures.SourceJar(root);
		UnitChecks.Write(build, new String(Safe.Read(build), StandardCharsets.UTF_8).replace("<javac ", "<javac classpath=\"\" "));
		UnitChecks.Write(root.resolve("src/GetSystemInfo.java"), "import support.Access;\npublic class GetSystemInfo { Access value; }\n");
		UnitChecks.Write(root.resolve(".classpath"), "<classpath><classpathentry kind='lib' path='../shared/support.jar'/></classpath>");
		Project p = AntAnalyzer.Analyze(root, "");
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Verify(p, null, project -> true);
		}
		Check(p.verified && p.result.classpath.contains("Ant 실행 [lib/support.jar]")
				&& p.result.classpath.contains("Gradle 실행 [lib/support.jar]"), p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
		Check(!Files.exists(root.resolve("lib")) && p.fingerprint.equals(Safe.Snapshot(root, null)), "검증 중 lib 생성 금지");
		Apply.Run(p, false, false);
		Check(root.equals(p.appliedPath) && Files.isRegularFile(root.resolve("lib/support.jar"))
				&& !Files.exists(p.backupPath.resolve("lib")) && !Files.exists(root.resolve(".classpath"))
				&& p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
		System.out.println("빈 Ant 클래스패스 및 Eclipse 단독 의존성 빌드와 신규 lib 생성 통과");
	}

	private static void EclipseChecks(Path parent) throws Exception {
		Path root = parent.resolve("app"), shared = parent.resolve("shared");
		Fixtures.Create(root, parent.resolve("unused"));
		Dependencies(root, parent.resolve("compiler"));
		Path source = UnitChecks.Write(shared.resolve("Access.java"),
				"package support; public class Access { public static int n() { return 37; } }");
		Check(ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", shared.toString(), source.toString()) == 0, "외부 JAR 준비");
		Path external = UnitChecks.Jar(shared.resolve("support.jar"),
				Collections.singletonMap("support/Access.class", Safe.Read(shared.resolve("support/Access.class"))), false);
		EclipseAnalysis(parent, external);
		EclipseOnly(parent);
		UnitChecks.Write(root.resolve("src/GetSystemInfo.java"), "import support.Access;\n"
				+ "public class GetSystemInfo { public static int value() { return Access.n() + Tool.n(); } }\n");
		Fixtures.Legacy(root.resolve("src/Legacy.java"), "MS949");
		UnitChecks.Jar(root.resolve("vendor/local.jar"), Collections.singletonMap("local.txt", new byte[]{1}), false);
		String absolute = external.toString().replace('\\', '/').replace("&", "&amp;").replace("'", "&apos;");
		Path file = UnitChecks.Write(root.resolve(".classpath"), "<classpath>\n"
				+ "\t<classpathentry kind='src' path='src'/>\n"
				+ "\t<classpathentry kind='con' path='org.eclipse.jdt.launching.JRE_CONTAINER'/>\n"
				+ "\t<classpathentry kind='lib' path='lib/tools-1.jar'/>\n"
				+ "\t<classpathentry kind='lib' path='vendor/local.jar'/>\n"
				+ "\t<classpathentry kind='lib' path='" + absolute + "'/>\n"
				+ "\t<classpathentry kind='lib' path='../shared/support.jar'/>\n"
				+ "\t<classpathentry kind='output' path='build/classes'/>\n</classpath>");
		UnitChecks.Write(root.resolve(".project"), "<projectDescription><name>app</name></projectDescription>");
		UnitChecks.Write(root.resolve(".settings/jdt/compiler.prefs"), "eclipse.preferences.version=1\n");
		Files.createDirectories(root.resolve(".settings/jdt/empty"));
		// 하위 프로젝트의 Eclipse 설정과 변환 대상이 아닌 파일은 그대로 유지
		Path child = root.resolve("child");
		UnitChecks.Write(child.resolve(".project"), "<projectDescription><name>child</name></projectDescription>");
		UnitChecks.Write(child.resolve(".classpath"), "<classpath/>");
		UnitChecks.Write(child.resolve(".settings/org.eclipse.jdt.core.prefs"), "eclipse.preferences.version=1\n");
		UnitChecks.Write(child.resolve(".factorypath"), "<factorypath/>");
		UnitChecks.Write(child.resolve("Child.launch"), "<launchConfiguration type='child'/>");
		Path other = UnitChecks.Write(root.resolve(".editorconfig"), "root = true\n");
		String nested = Safe.Snapshot(child, null), keep = Safe.Hash(other);
		String before = Safe.Snapshot(root, null), hash = Safe.Hash(external);
		Project p = AntAnalyzer.Analyze(root, "");
		List<String> expected = Arrays.asList("lib/extra-1.jar", "lib/tools-1.jar", "vendor/local.jar", "lib/support.jar");
		Check(p.Analyzed() && p.eclipse.NeedsApproval() && new ArrayList<>(p.classpath).equals(expected)
				&& new ArrayList<>(p.eclipse.added).equals(expected.subList(2, 4))
				&& p.eclipse.copies.equals(Collections.singletonMap("lib/support.jar", external)), p.Summary());
		Check(p.script.contains("implementation files(") && p.script.contains("'lib/support.jar'")
				&& !p.script.contains("shared/") && !p.script.contains("shared\\"), p.script);

		Project.Options skip = Options();
		skip.mode = Project.Mode.SKIP;
		try (Builds builds = new Builds(skip, s -> {})) {
			builds.Verify(p, q -> true);
			Check(!p.Ready() && !p.eclipseApproved, "검증 생략 시에도 Eclipse JAR 승인 필요");
			builds.Verify(p, q -> true, q -> true);
			Check(p.Ready() && p.skipped && p.eclipseApproved, p.reason);
			byte[] original = Safe.Read(external);
			UnitChecks.Library(external, "2");
			Apply.Run(p, true, false);
			Check(!p.Ready() && p.appliedPath == null && before.equals(Safe.Snapshot(root, null)), "외부 JAR 변경 후 적용 차단");
			builds.Verify(p, q -> true, q -> true);
			Check(!p.Ready(), "분석 후 변경된 외부 JAR 승인 차단");
			Files.write(external, original);
		}

		p = AntAnalyzer.Analyze(root, "");
		Path copy = root.resolve("lib/support.jar");
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Verify(p, q -> true, q -> false);
			Check(!p.Ready() && !p.eclipseApproved && p.antLog.isEmpty() && p.gradleLog.isEmpty(), "미승인 JAR 빌드 차단");
			builds.Verify(p, q -> true, q -> true);
			Check(p.verified && p.encodingApproved && p.eclipseApproved && p.ant.equals("성공") && p.gradle.equals("성공"),
					p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Check(p.result.classpath.contains("Ant 실행 " + expected) && p.result.classpath.contains("Gradle 실행 " + expected),
					p.result.classpath);
			Check(before.equals(Safe.Snapshot(root, null)) && hash.equals(Safe.Hash(external)), "검증 중 원본 변경");
			Apply.Run(p, false, false);
			Check(root.equals(p.appliedPath) && parent.resolve("app_ant").equals(p.backupPath)
					&& before.equals(Safe.Snapshot(p.backupPath, null)) && hash.equals(Safe.Hash(copy))
					&& hash.equals(Safe.Hash(external)), p.ApplyDetail());
			Check(Files.notExists(file) && Files.notExists(root.resolve(".project")) && Files.notExists(root.resolve(".settings"))
					&& Files.isDirectory(p.backupPath.resolve(".settings/jdt/empty")), "Eclipse 설정 백업 후 현재 폴더에서 제거");
			Check(nested.equals(Safe.Snapshot(child, null)) && keep.equals(Safe.Hash(other)), "하위 프로젝트 및 기타 설정 보존");
			// 적용 후에는 Eclipse에서 참조하던 외부 파일이 없어도 Gradle 단독 빌드가 가능해야 함
			Files.delete(external);
			builds.Run(false, root, p);
		}
		Path jar = root.resolve("build-gradle/libs/hello.jar");
		try (java.net.URLClassLoader loader = new java.net.URLClassLoader(new java.net.URL[]{jar.toUri().toURL(),
				copy.toUri().toURL(), root.resolve("lib/tools-1.jar").toUri().toURL()}, null)) {
			Check(Integer.valueOf(44).equals(loader.loadClass("GetSystemInfo").getMethod("value").invoke(null)), "Ant와 Eclipse 의존성 실행");
		}
		for (String type : Arrays.asList("json", "csv")) {
			Path report = parent.resolve("eclipse." + type);
			Report.Save(report, Collections.singletonList(p));
			String text = new String(Safe.Read(report), StandardCharsets.UTF_8);
			Check(text.contains("lib/support.jar") && text.contains(hash) && text.contains("Eclipse JAR 승인") && text.contains("복사한 JAR")
					&& text.contains("삭제한 Eclipse 설정") && text.contains(".project") && text.contains(".settings"), text);
		}
		System.out.println("Eclipse 외부 JAR 승인, Ant 의존성 유지, 혼합 소스 검증, Eclipse 설정 백업·제거 및 외부 경로 없이 Gradle 재빌드·실행 통과");
	}

	private static void FactoryLaunch(Path parent) throws Exception {
		Path root = parent.resolve("demo");
		Fixtures.SourceJar(root);
		Path external = Fixtures.Processor(parent.resolve("processor"));
		String absolute = external.toString().replace('\\', '/').replace("&", "&amp;").replace("'", "&apos;");
		Path factory = UnitChecks.Write(root.resolve(".factorypath"), "<factorypath>\n"
				+ "\t<factorypathentry kind='EXTJAR' enabled='true' runInBatchMode='false' id='" + absolute + "'/>\n"
				+ "</factorypath>\n");
		UnitChecks.Write(root.resolve(".settings/org.eclipse.jdt.core.prefs"), "eclipse.preferences.version=1\n"
				+ "org.eclipse.jdt.core.compiler.processAnnotations=enabled\n");
		UnitChecks.Write(root.resolve(".settings/org.eclipse.jdt.apt.core.prefs"), "eclipse.preferences.version=1\n"
				+ "org.eclipse.jdt.apt.aptEnabled=true\norg.eclipse.jdt.apt.processorOptions/demoFlag=ok\n");
		Path launch = UnitChecks.Write(root.resolve("launches/Demo.launch"),
				"<launchConfiguration type='org.eclipse.jdt.launching.localJavaApplication'>\n"
				+ "\t<stringAttribute key='org.eclipse.jdt.launching.MAIN_TYPE' value='Version'/>\n"
				+ "\t<stringAttribute key='org.eclipse.jdt.launching.PROGRAM_ARGUMENTS' value='\"two words\" last'/>\n"
				+ "\t<stringAttribute key='org.eclipse.jdt.launching.VM_ARGUMENTS' value='-Ddemo.flag=on'/>\n"
				+ "\t<stringAttribute key='org.eclipse.jdt.launching.WORKING_DIRECTORY' value='${project_loc}/work'/>\n"
				+ "\t<mapAttribute key='org.eclipse.debug.core.environmentVariables'>\n"
				+ "\t\t<mapEntry key='DEMO_MODE' value='test'/>\n\t</mapAttribute>\n</launchConfiguration>\n");
		UnitChecks.Write(root.resolve("work/marker.txt"), "work");
		// 생성된 클래스가 없으면 컴파일할 수 없고 프로세서 옵션이 다르면 출력값이 달라짐
		UnitChecks.Write(root.resolve("src/Version.java"), "public class Version {\n"
				+ "\tpublic static void main(String[] args) {\n"
				+ "\t\tSystem.out.println(\"RUN_DEMO=\" + generated.Answer.value() + \"|\" + java.util.Arrays.toString(args)\n"
				+ "\t\t\t\t+ \"|\" + System.getProperty(\"demo.flag\") + \"|\" + System.getenv(\"DEMO_MODE\")\n"
				+ "\t\t\t\t+ \"|\" + new java.io.File(\"marker.txt\").isFile());\n"
				+ "\t}\n}\n");
		String before = Safe.Snapshot(root, null), hash = Safe.Hash(external);
		Project p = AntAnalyzer.Analyze(root, "");
		Check(p.Analyzed() && p.factory.jars.contains("lib/generator.jar") && !p.classpath.contains("lib/generator.jar")
				&& p.eclipseFiles.containsAll(Arrays.asList(".factorypath", ".settings", "launches/Demo.launch")), p.Summary());
		Check(p.script.contains("annotationProcessor") && p.script.contains("runDemo") && !p.script.contains(absolute), p.script);
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Verify(p, q -> true, q -> true, q -> false);
			Check(!p.Ready() && !p.factoryApproved && p.antLog.isEmpty() && p.gradleLog.isEmpty(), "미승인 프로세서 빌드 차단");
			builds.Verify(p, q -> true, q -> true, q -> true);
			Check(p.verified && p.factoryApproved && p.ant.equals("성공") && p.gradle.equals("성공"),
					p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Check(p.result.files.stream().anyMatch(line -> line.contains("  generated/Answer.class  ")), p.result.Summary());
			Check(!p.gradleLog.contains("RUN_DEMO=") && !p.antLog.contains("RUN_DEMO="), "검증 중 실행 구성 자동 실행");
			Check(before.equals(Safe.Snapshot(root, null)), "프로세서 검증 중 원본 변경");
			Apply.Run(p, false, false);
			Check(root.equals(p.appliedPath) && parent.resolve("demo_ant").equals(p.backupPath)
					&& before.equals(Safe.Snapshot(p.backupPath, null)) && hash.equals(Safe.Hash(root.resolve("lib/generator.jar")))
					&& hash.equals(Safe.Hash(external)), p.ApplyDetail());
			Check(Files.notExists(factory) && Files.notExists(launch) && Files.notExists(root.resolve(".settings")),
					"프로세서 및 실행 설정 백업 후 현재 폴더에서 제거");
			// 전환한 프로젝트의 로컬 JAR만 사용해 빌드한 후 테스트용 실행 구성을 직접 호출
			Files.delete(external);
			try {
				builds.Run(false, root, p);
				Check(!p.gradleLog.contains("RUN_DEMO="), "Gradle 빌드 중 실행 구성 자동 실행");
				Archive jar = Archive.Read(root.resolve("build-gradle/libs/app.jar"), false);
				Check(jar.files.containsKey("generated/Answer.class"), jar.order);
				builds.Run("runDemo", root, p);
			} catch (IOException e) {
				throw new AssertionError(p.gradleLog, e);
			}
			Check(p.gradleLog.contains("RUN_DEMO=37|[two words, last]|on|test|true"), p.gradleLog);
		}
		for (String type : Arrays.asList("json", "csv")) {
			Path report = parent.resolve("factory." + type);
			Report.Save(report, Collections.singletonList(p));
			String text = new String(Safe.Read(report), StandardCharsets.UTF_8);
			Check(text.contains(".factorypath") && text.contains("lib/generator.jar") && text.contains(hash)
					&& text.contains("launches/Demo.launch") && text.contains("runDemo"), text);
		}
		System.out.println("프로세서 승인 및 소스 생성, Eclipse 설정 백업·제거, Gradle 재빌드 및 실행 구성 확인 통과");
	}

	static Path Baseline(Path root, Path temp, Project.Options options) throws Exception {
		Path work = temp.resolve("independent");
		Safe.Snapshot(root, work);
		String java = Paths.get(options.jdk, "bin", File.separatorChar == (char)92 ? "java.exe" : "java").toString();
		String classpath = Paths.get(options.ant, "lib") + File.separator + "*";
		Path compiler = Paths.get(options.jdk, "lib", "tools.jar");
		if (Files.isRegularFile(compiler)) {
			classpath += File.pathSeparator + compiler;
		}
		Process process = new ProcessBuilder(java, "-cp", classpath,
				"org.apache.tools.ant.Main", "jar").directory(work.toFile()).inheritIO().start();
		Check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0, "기존 Ant JAR 생성");
		return work.resolve("dist/hello.jar");
	}

	private static void EncodingChecks(Path temp) throws Exception {
		Path source = temp.resolve("혼합 소스");
		Fixtures.SourceJar(source);
		Path legacy = Fixtures.Legacy(source.resolve("src/Legacy.java"), "MS949");
		UnitChecks.Write(source.resolve("src/Version.java"), "public class Version { String s = \"한글\"; }\n");
		UnitChecks.Write(source.resolve("src/demo/Helper.java"), "\ufeffpackage demo; public class Helper {}\n");
		Project p = AntAnalyzer.Analyze(source, "");
		Check(p.charset.changes.size() == 2 && p.charset.changes.containsKey("src/Legacy.java")
				&& p.charset.changes.containsKey("src/demo/Helper.java"), p.charset.Summary());
		String hash = Safe.Hash(legacy);
		Check(Safe.Hex(Safe.Read(legacy)).contains("b0a1"), "0xB0 재현 소스");
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Verify(p, project -> false);
			Check(!p.Ready() && p.reason.contains("미승인") && p.antLog.isEmpty() && p.gradleLog.isEmpty(), p.reason);
			builds.Verify(p, project -> true);
			Check(p.verified && p.encodingApproved && p.ant.equals("성공") && p.gradle.equals("성공"),
					p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
			Check(p.fingerprint.equals(Safe.Snapshot(source, null)), "혼합 인코딩 원본 변경");
			Check(p.result.encodings.size() == 2 && p.result.differences.isEmpty()
					&& p.Status().equals(Comparison.ENCODING) && !p.Evaluate(true) && p.Evaluate(false), p.result.Summary());
			Check(!p.script.contains("prepareJavaSources") && !p.script.contains("amazingAntSources")
					&& p.script.contains("options.encoding = 'UTF-8'"), p.script);
			Apply.Run(p, true, false);
			Check(p.appliedPath != null && p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
			builds.Run(false, source, p);
		}
		Path jar = source.resolve("build-gradle/libs/app.jar");
		byte[] original = Safe.Read(p.backupPath.resolve("src/Legacy.java"));
		byte[] converted = new String(original, "MS949").getBytes(StandardCharsets.UTF_8);
		Check(hash.equals(Safe.Hash(p.backupPath.resolve("src/Legacy.java"))) && !hash.equals(Safe.Hash(legacy))
				&& Arrays.equals(converted, Safe.Read(legacy)) && Safe.Hash(legacy).equals(Archive.Read(jar, false).files.get("Legacy.java").hash)
				&& !Files.exists(source.resolve("build-gradle/tmp/amazingAntSources")), "MS949 원본 백업 및 Gradle 프로젝트와 JAR의 UTF-8 소스");
		Check(!new String(Safe.Read(source.resolve("src/demo/Helper.java")), StandardCharsets.UTF_8).startsWith("\ufeff")
				&& Safe.Hash(source.resolve("src/Version.java")).equals(Safe.Hash(p.backupPath.resolve("src/Version.java"))),
				"BOM 제거 및 기존 UTF-8 유지");
		for (String type : Arrays.asList("json", "csv")) {
			Path report = temp.resolve("encoding." + type);
			Report.Save(report, Collections.singletonList(p));
			String contents = new String(Safe.Read(report), StandardCharsets.UTF_8);
			Check(contents.contains("JAR 소스 인코딩 차이") && contents.contains("변환한 소스")
					&& contents.contains("src/Legacy.java") && contents.contains("MS949"), contents);
		}
		try (java.net.URLClassLoader loader = new java.net.URLClassLoader(new java.net.URL[]{jar.toUri().toURL()}, null)) {
			Check("가나다".equals(loader.loadClass("Legacy").getField("name").get(null)), "컴파일한 한글 문자열 확인");
		}
		System.out.println("MS949(0xB0)·BOM 원본 백업, UTF-8 변환, JAR 인코딩 차이 2건, 적용 후 Gradle 빌드와 한글 문자열 확인 통과");

		Path single = temp.resolve("설정 변경");
		Fixtures.Create(single, temp.resolve("unused"));
		Path file = single.resolve("src/demo/Hello.java");
		String text = new String(Safe.Read(file), StandardCharsets.UTF_8);
		Files.write(file, text.getBytes(java.nio.charset.Charset.forName("MS949")));
		for (String encoding : Arrays.asList("MS949", "EUC-KR")) {
			Project changed = AntAnalyzer.Analyze(single, "", Collections.singletonMap(SourceEncoding.Key(single), encoding));
			Check(changed.encoding.equals("UTF-8") && changed.charset.changes.isEmpty()
					&& changed.script.contains("options.encoding = '" + encoding + "'"), changed.charset.Summary());
			Verify(changed, Options());
			Check(changed.antLog.contains(encoding) && changed.fingerprint.equals(Safe.Snapshot(single, null)), changed.antLog);
		}
		System.out.println("import XML의 UTF-8 선언에 MS949 및 EUC-KR 지정, 실제 Ant 및 Gradle 빌드·비교 통과");
	}

	private static void SkipChecks(Path root) throws Exception {
		Fixtures.SourceJar(root);
		Fixtures.Legacy(root.resolve("src/Legacy.java"), "MS949");
		String text = "public class Version { String name = \"가\"; }\r\n";
		Path version = UnitChecks.Write(root.resolve("src/Version.java"), text);
		Project p = AntAnalyzer.Analyze(root, "", Collections.singletonMap(SourceEncoding.Key(root), "MS949"));
		Project.Options options = new Project.Options();
		options.jdk = options.ant = options.gradle = "missing";
		options.mode = Project.Mode.SKIP;
		options.strict = true;
		try (Builds builds = new Builds(options, s -> { throw new AssertionError(s); })) {
			builds.Verify(p, null);
			Check(!p.Ready() && !p.encodingApproved, "검증 생략 시에도 변환 확인 필수");
		}
		try (Builds builds = new Builds(options, s -> {})) {
			builds.Verify(p, q -> true);
			Check(p.Ready() && p.skipped && !p.verified && !p.Evaluate(false) && p.result == null
					&& p.antLog.isEmpty() && p.gradleLog.isEmpty() && p.Status().equals("검증 안 함"), p.reason);
			Apply.Run(p, false, false);
			Check(p.applied.contains("확인 필요") && !Files.exists(root.resolve("build.gradle")), p.applied);
			Path file = UnitChecks.Write(root.resolve("changed"), "changed");
			Apply.Run(p, true, false);
			Check(!p.Ready() && p.applied.contains("변경") && !Files.exists(root.resolve("build.gradle")), p.applied);
			Files.delete(file);
			builds.Verify(p, q -> true);
			Apply.Run(p, true, true);
			Check(p.appliedPath != null && !p.verified && p.skipped && p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), p.ApplyDetail());
		}
		try (Builds builds = new Builds(Options(), s -> {})) {
			builds.Run(false, root, p);
		}
		Check(Files.exists(root.resolve("build-gradle/libs/app.jar")) && Arrays.equals(Safe.Read(version), text.getBytes("MS949"))
				&& Arrays.equals(Safe.Read(p.backupPath.resolve("src/Version.java")), text.getBytes(StandardCharsets.UTF_8)),
				"검증 생략 후 MS949 소스 변환과 실제 Gradle 빌드");
		System.out.println("빌드 도구 없이 검증 생략, 승인 및 변경 감지, 백업 후 적용 및 실제 Gradle 빌드 통과");
	}

	private static void ApplyChecks(Project p, Project.Options options) throws Exception {
		Path build = p.root.resolve("build.gradle"), settings = p.root.resolve("settings.gradle");
		Verify(p, options);
		Apply.Run(p, true, true);
		Check(!Files.exists(build) && !p.verified && p.strict, "엄격 검증 적용 차단");
		Check(p.Evaluate(false) && p.verified && !p.strict, "일반 검증 전환");
		Apply.Run(p, true, false, () -> UnitChecks.Write(settings, "경합 파일"));
		Check(!Files.exists(build) && new String(Safe.Read(settings), StandardCharsets.UTF_8).equals("경합 파일"), "롤백");
		Apply.Run(p, true, false);
		Check(!Files.exists(build) && p.applied.contains("기존 파일"), p.applied);
		Files.delete(settings);
		Apply.Run(p, true, false, () -> UnitChecks.Write(build, "동시 수정 보존"));
		Check(!Files.exists(settings) && new String(Safe.Read(build), StandardCharsets.UTF_8).equals("동시 수정 보존"), "동시 수정 덮어쓰기");
		Files.delete(build);
		String target = p.target;
		p.target = "missing-ant-target";
		new Builds(options, s -> {}).Verify(p);
		Check(!p.verified && p.ant.equals("실패") && p.gradle.equals("대기") && p.result == null && !p.Ready(), p.reason);
		p.target = target;
		Verify(p, options);
		Apply.Run(p, true, false);
		Check(p.applied.equals("적용 완료") && Files.isRegularFile(settings) && Files.isRegularFile(build), p.applied);
		Check(!Files.exists(p.root.resolve("gradlew")) && !Files.exists(p.root.resolve("build.xml"))
				&& p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), "Wrapper 또는 Ant 백업");
		System.out.println("엄격 검증, 경합 롤백, 덮어쓰기 차단, Ant 실패 후 중단 및 재검증 후 적용 통과");
	}

	private static void ProcessChecks(Path temp) throws Exception {
		Project.Options options = Options();
		Project project = new Project(temp);
		String java = Paths.get(options.jdk, "bin", File.separatorChar == (char)92 ? "java.exe" : "java").toString();
		ProcessBuilder command = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
				IntegrationChecks.class.getName(), "pause");
		options.timeout = 2;
		try {
			new Builds(options, s -> {}).Execute(command, false, project);
			throw new AssertionError("시간 초과 미처리");
		} catch (IOException e) {
			Check(e.getMessage().contains("시간 초과") && project.gradleLog.contains("READY")
					&& !project.gradleLog.contains("privateValue"), e);
		}
		CountDownLatch started = new CountDownLatch(1);
		AtomicBoolean stopped = new AtomicBoolean();
		options.timeout = 30;
		Thread thread = new Thread(() -> {
			try {
				new Builds(options, s -> started.countDown()).Execute(command, false, project);
			} catch (CancellationException e) {
				stopped.set(true);
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
		thread.start();
		Check(started.await(10, TimeUnit.SECONDS), "프로세스 기동");
		thread.interrupt();
		thread.join(8000);
		Check(stopped.get() && !thread.isAlive(), "빌드 프로세스 취소");
		System.out.println("실제 프로세스 시간 초과, 민감정보 가림 및 취소 통과");
	}

	public static void main(String[] args) throws Exception {
		if (args.length > 0 && args[0].equals("pause")) {
			System.out.println("READY");
			System.out.println("password=privateValue");
			Thread.sleep(60000);
			return;
		}
		Distribution();
		Path temp = Files.createTempDirectory("AmazingAnt-test-").toRealPath();
		try {
			if (args.length == 0 || args[0].equals("clean")) {
				CleanProjectChecks(temp.resolve("정리"));
				if (args.length > 0) {
					return;
				}
			}
			if (args.length == 0 || args[0].equals("compat")) {
				DependencyChecks.Build(temp.resolve("dependencies"));
				DependencyChecks.External(temp.resolve("external"));
				JunitChecks.Build(temp.resolve("junit"));
				ForceChecks.Build(temp.resolve("force"));
				IdeChecks.Build(temp.resolve("ide"));
				IdeChecks.Unresolved(temp.resolve("unresolved"));
				if (args.length > 0) {
					return;
				}
			}
			FactoryLaunch(temp.resolve("factory"));
			if (args.length == 1 && args[0].equals("factory")) {
				return;
			}
			EclipseChecks(temp.resolve("Eclipse JAR"));
			if (args.length == 1 && args[0].equals("eclipse")) {
				return;
			}
			EncodingChecks(temp);
			SkipChecks(temp.resolve("검증 생략"));
			ProcessChecks(temp);
			JarInputs(temp.resolve("소스 포함"));
			Path batch = temp.resolve("일괄 전환");
			Fixtures.Create(batch);
			Project.Options options = Options();
			if ("1.8".equals(System.getProperty("java.specification.version"))) {
				Path second = batch.resolve("second");
				Project unsupported = AntAnalyzer.Analyze(second, "");
				new Builds(options, s -> {}).Verify(unsupported);
				Check(!unsupported.verified && unsupported.release.equals("11")
						&& unsupported.gradle.equals("실패") && unsupported.gradleLog.contains("release"),
						unsupported.reason + "\n" + unsupported.antLog + "\n" + unsupported.gradleLog);
				System.out.println("JDK 8에서 Java 11 release 검증 실패 확인");
				// 일괄 빌드는 임시 사본에만 Java 8 컴파일 옵션 적용
				Path xml = second.resolve("build.xml");
				String value = new String(Safe.Read(xml), StandardCharsets.UTF_8);
				UnitChecks.Write(xml, value.replace("release=\"11\"", "source=\"1.8\" target=\"1.8\""));
			}
			Path hello = batch.resolve("hello");
			Dependencies(hello, temp.resolve("library"));
			UnitChecks.Write(hello.resolve(".git/HEAD"), "검증 전");
			String original = Safe.Snapshot(batch, null);
			List<Project> projects = Workflow.Analyze(batch, "", System.out::println);
			Check(projects.size() == 2, projects.size());
			Batch(projects);
			Check(original.equals(Safe.Snapshot(batch, null)), "검증 중 원본 변경");
			Path checks = temp.resolve("전환 확인");
			Safe.Snapshot(batch, checks);
			BackupChecks(batch, projects);
			Check(new String(Safe.Read(hello.resolve(".git/HEAD")), StandardCharsets.UTF_8).equals("검증 전"), "메타데이터 변경");
			hello = checks.resolve("hello");
			projects = Workflow.Analyze(checks, "", System.out::println);
			Project first = projects.get(0), second = projects.get(1);
			Verify(second, options);
			Check(first.classpath.size() == 2 && first.libraries.size() == 3 && first.script.contains("implementation files("), first.Summary());
			Path baseline = Baseline(hello, temp, options);
			Archive archive = Archive.Read(baseline, false);
			Check(archive.files.containsKey("config/message.txt") && !archive.files.containsKey("config/private.txt"), archive.order);
			UnitChecks.Write(second.root.resolve("src/changed.txt"), "changed");
			Apply.Run(second, true, false);
			Check(!Files.exists(second.root.resolve("build.gradle")) && second.applied.contains("변경"), second.applied);
			Files.delete(second.root.resolve("src/changed.txt"));
			Check(!second.Evaluate(true) && !second.Evaluate(false) && !second.verified, "원본 변경 후 판정 복원 차단");
			Apply.Run(second, true, false);
			Check(!Files.exists(second.root.resolve("build.gradle")), "원본 변경 후 재검증 없이 적용 차단");
			Check(original.equals(Safe.Snapshot(checks, null)), "실패 프로젝트 변경");
			ApplyChecks(first, options);
			// Gradle의 클래스 제외로 실제 JAR 불일치를 발생시켜 적용 차단 확인
			second.script += "\njar { exclude '**/*.class' }\n";
			new Builds(options, s -> {}).Verify(second);
			Check(!second.verified && second.result != null && second.Status().contains("클래스 불일치"), second.reason);
			Check(!second.Evaluate(true) && !second.Evaluate(false) && second.reason.contains("클래스 불일치"),
					"검증 기준 전환 후 실제 불일치 유지");
			Apply.Run(second, true, false);
			Check(!Files.exists(second.root.resolve("build.gradle")), "불일치 결과 적용 차단");
			Path reports = Paths.get(System.getProperty("amazingant.reports", temp.toString()));
			Files.createDirectories(reports);
			Report.Save(reports.resolve("batch.json"), projects);
			Report.Save(reports.resolve("batch.csv"), projects);
			System.out.println("백업 및 형상관리 메타데이터 무결성, 원본 변경 감지, 불일치 차단 및 보고서 저장 통과");
		} finally {
			Safe.RemoveTree(temp);
		}
	}
}
