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
