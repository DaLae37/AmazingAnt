package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

final class Builds implements AutoCloseable {
	private static final boolean WINDOWS = File.separatorChar == '\\';
	private static final int LOG_LIMIT = 256 * 1024;
	private final Project.Options options;
	private final Consumer<String> log;
	private Path bundled;

	Builds(Project.Options options, Consumer<String> log) {
		this.options = options;
		this.log = log;
	}

	public void close() {
		if (bundled != null) {
			try {
				RemoveWorkspace(bundled);
			} catch (IOException e) {
				log.accept("임시 디렉터리 정리 확인 필요 " + bundled + " " + Safe.Error(e));
			}
			bundled = null;
		}
	}

	private Path Home(String name, String setting, Path jdk, Project p) throws IOException {
		// 내장판은 일괄 검증 시 한 번만 풀어 사용하고 실패해도 외부 도구로 전환하지 않음
		if (BundledTools.INCLUDED) {
			if (bundled == null) {
				bundled = Files.createTempDirectory("AmazingAnt-tools-").toRealPath();
				try {
					if (bundled.startsWith(p.root)) {
						throw new IOException("프로젝트 외부에 임시 디렉터리 필요");
					}
					BundledTools.Prepare(bundled, jdk, log);
				} catch (IOException | RuntimeException e) {
					close();
					throw e;
				}
			}
			return bundled;
		}
		// 비내장판은 직접 지정한 경로, 환경 변수, PATH 순으로 확인
		String value = setting.trim().isEmpty() ? System.getenv(name.toUpperCase(Locale.ROOT) + "_HOME") : setting;
		Path path = null;
		if (value != null && !value.trim().isEmpty()) {
			path = Paths.get(value).toRealPath();
		} else {
			for (String part : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator)) {
				if (part.isEmpty() || !Paths.get(part).isAbsolute()) {
					continue;
				}
				Path bin = Paths.get(part, name + (WINDOWS ? ".bat" : ""));
				if (Files.isRegularFile(bin)) {
					path = bin.toRealPath();
					break;
				}
			}
		}
		if (path == null) {
			throw new IOException(name + " 설치 경로를 설정하세요.");
		}
		if (Files.isRegularFile(path)) {
			path = path.getParent();
		}
		if (path.endsWith("bin") || path.endsWith("lib")) {
			path = path.getParent();
		}
		if (Files.isDirectory(path.resolve("libexec/lib"))) {
			path = path.resolve("libexec");
		}
		if (!Files.isDirectory(path.resolve("lib"))) {
			throw new IOException(name + " 설치 폴더의 lib 경로를 확인하세요.");
		}
		log.accept((name.equals("ant") ? "Ant" : "Gradle") + " 설치 경로  " + path);
		return path;
	}

	private List<String> Tool(boolean ant, Path work, Project p, String task) throws IOException {
		Path jdk = Paths.get(options.jdk).toRealPath();
		if (!Files.isRegularFile(jdk.resolve(WINDOWS ? "bin/javac.exe" : "bin/javac"))) {
			throw new IOException("JDK 설치 경로 확인 필요");
		}
		Path java = jdk.resolve(WINDOWS ? "bin/java.exe" : "bin/java");
		// 로그는 UTF-8로 수집하고 Java 소스는 Ant와 Gradle의 컴파일 옵션으로 별도 지정
		List<String> command = new ArrayList<>(Arrays.asList(java.toString(), "-Dfile.encoding=UTF-8",
				"-Duser.home=" + work.getParent().resolve("home")));
		if (ant) {
			Path home = Home("ant", options.ant, jdk, p);
			List<String> jars = new ArrayList<>();
			try (DirectoryStream<Path> files = Files.newDirectoryStream(home.resolve("lib"))) {
				for (Path file : files) {
					if (file.getFileName().toString().matches("ant(-launcher)?(-[0-9.]+)?\\.jar")) {
						jars.add(file.toString());
					}
				}
			}
			if (jars.isEmpty()) {
				throw new IOException("Ant JAR 누락");
			}
			// JDK 8은 Ant Main을 직접 실행할 때 javac가 포함된 tools.jar 필요
			Path compiler = jdk.resolve("lib/tools.jar");
			if (Files.isRegularFile(compiler)) {
				jars.add(compiler.toString());
			}
			Collections.addAll(command, "-Dant.home=" + home, "-cp", String.join(File.pathSeparator, jars),
					"org.apache.tools.ant.Main", "-verbose", "-f", "build.xml", p.target);
		} else {
			Path home = Home("gradle", options.gradle, jdk, p);
			Path launcher = null;
			try (DirectoryStream<Path> files = Files.newDirectoryStream(home.resolve("lib"))) {
				for (Path file : files) {
					if (file.getFileName().toString().matches("gradle-(gradle-cli-main|launcher)-[0-9].*\\.jar")) {
						launcher = file;
						if (file.getFileName().toString().startsWith("gradle-gradle-cli-main")) {
							break;
						}
					}
				}
			}
			if (launcher == null) {
				throw new IOException("Gradle 실행 JAR 누락");
			}
			Path init = work.getParent().resolve("classpath.gradle");
			Files.write(init, Arrays.asList("allprojects { proj ->",
					"    tasks.withType(JavaCompile).configureEach { task ->",
					"        doFirst { task.classpath.each { println 'AMAZINGANT_CP=' + proj.relativePath(it) } }",
					"    }", "}"), StandardCharsets.UTF_8);
			Collections.addAll(command, "-cp", launcher.toString(), "org.gradle.launcher.GradleMain",
					"--offline", "--no-daemon", "--console=plain", "--max-workers=2",
					"-Dorg.gradle.java.installations.auto-download=false", "--init-script", init.toString(), task);
		}
		return command;
	}

	private static void Stop(Process process) {
		// Java 9 이상에서는 Gradle이 시작한 자식 프로세스도 종료
		try {
			Class<?> handle = Class.forName("java.lang.ProcessHandle");
			try (Stream<?> children = (Stream<?>)Process.class.getMethod("descendants").invoke(process)) {
				children.forEach(child -> {
					try {
						handle.getMethod("destroyForcibly").invoke(child);
					} catch (ReflectiveOperationException ignored) {
					}
				});
			}
		} catch (ReflectiveOperationException ignored) {
		}
		process.destroyForcibly();
		try {
			process.waitFor(5, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void Capture(Process process, StringBuffer buffer, boolean ant) {
		try (Reader in = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
			StringBuilder line = new StringBuilder();
			int c;
			while ((c = in.read()) != -1) {
				if (c != '\n') {
					if (line.length() < 8192 && c != '\r') {
						line.append((char)c);
					}
					continue;
				}
				String value = Safe.Redact(line.toString());
				line.setLength(0);
				if (buffer.length() < LOG_LIMIT) {
					buffer.append(value).append('\n');
					if (!value.trim().isEmpty() && (!ant || value.contains("[javac]") || value.contains("[jar]")
							|| value.contains("BUILD ") || value.contains("error"))) {
						log.accept(value);
					}
				}
			}
		} catch (IOException ignored) {
			// 취소 시 프로세스와 함께 스트림 종료
		}
	}

	void Run(boolean ant, Path work, Project p) throws IOException {
		Run(ant ? null : "jar", work, p);
	}

	// 검증에서는 jar만 호출. JavaExec 작업은 사용자가 별도로 실행
	void Run(String task, Path work, Project p) throws IOException {
		Safe.Check();
		if (!p.Approved()) {
			throw new IOException("Eclipse 의존성 또는 어노테이션 프로세서 미승인");
		}
		boolean ant = task == null;
		if (ant && p.skipAnt) {
			throw new IOException("clean 삭제 작업이 포함된 Ant Target은 자동 실행하지 않습니다.");
		}
		ProcessBuilder builder = new ProcessBuilder(Tool(ant, work, p, task)).directory(work.toFile()).redirectErrorStream(true);
		Map<String, String> env = builder.environment();
		// 사용자 환경에 설정된 JVM 옵션이나 Gradle 초기화 스크립트가 검증에 영향을 주지 않도록 분리
		env.keySet().removeIf(key -> !Arrays.asList("PATH", "SYSTEMROOT", "WINDIR", "TEMP", "TMP", "TMPDIR",
				"LANG", "LC_ALL", "PATHEXT", "COMSPEC", "NUMBER_OF_PROCESSORS").contains(key.toUpperCase(Locale.ROOT)));
		env.put("JAVA_HOME", options.jdk);
		env.put("GRADLE_USER_HOME", work.getParent().resolve("cache").toString());
		env.put("HOME", work.getParent().resolve("home").toString());
		Execute(builder, ant, p);
	}

	void Execute(ProcessBuilder builder, boolean ant, Project p) throws IOException {
		Safe.Check();
		Process process = builder.start();
		StringBuffer buffer = new StringBuffer();
		Thread reader = new Thread(() -> Capture(process, buffer, ant), "AmazingAnt-log");
		reader.setDaemon(true);
		reader.start();
		try {
			process.getOutputStream().close();
			if (!process.waitFor(options.timeout, TimeUnit.SECONDS)) {
				throw new IOException("빌드 시간 초과 (" + options.timeout + "초)");
			}
			reader.join(3000);
			if (process.exitValue() != 0) {
				throw new IOException("빌드 종료 코드 " + process.exitValue());
			}
		} catch (InterruptedException e) {
			throw new CancellationException();
		} finally {
			if (process.isAlive()) {
				Stop(process);
			}
			if (ant) {
				p.antLog = buffer.toString();
			} else {
				p.gradleLog = buffer.toString();
			}
		}
	}

	// 같은 클래스가 여러 JAR에 포함될 수 있어 클래스패스에 지정한 순서까지 비교
	private static void CheckClasspath(Project p, Path antDir) {
		List<String> expected = new ArrayList<>(p.classpath), gradle = new ArrayList<>(), ant = new ArrayList<>();
		for (String line : p.gradleLog.split("\n")) {
			if (line.startsWith("AMAZINGANT_CP=")) {
				gradle.add(line.substring("AMAZINGANT_CP=".length()).replace('\\', '/'));
			}
		}
		boolean next = false;
		for (String line : p.antLog.split("\n")) {
			String value = line.replace("[javac]", "").trim().replace("'", "");
			if (next) {
				for (String part : value.split(File.pathSeparator)) {
					if (part.startsWith(antDir.toString()) && part.toLowerCase(Locale.ROOT).endsWith(".jar")) {
						ant.add(antDir.relativize(Paths.get(part)).toString().replace('\\', '/'));
					}
				}
				break;
			}
			next = value.equals("-classpath");
		}
		List<String> original = new ArrayList<>(expected);
		original.removeAll(p.eclipse.added);
		original.removeAll(p.dependencies.added);
		p.result.classpath = "Ant 명시 " + original + (p.eclipse.added.isEmpty() ? "" : " / Eclipse 추가 " + p.eclipse.added)
				+ (p.dependencies.added.isEmpty() ? "" : " / Manifest 추가 " + p.dependencies.added)
				+ " / Ant 실행 " + (next ? ant : "확인 불가") + " / Gradle 실행 " + gradle;
		if (!expected.equals(gradle) || next && !ant.equals(gradle)) {
			p.result.types.add("라이브러리 불일치");
			p.result.differences.add(p.result.classpath);
		}
	}

	private static void RemoveWorkspace(Path temp) throws IOException {
		// Windows에서 Gradle 종료 직후 네이티브 DLL이 잠시 사용 중인 경우에만 재시도
		boolean interrupted = Thread.interrupted();
		try {
			for (int attempt = 0; ; attempt++) {
				try {
					Safe.RemoveTree(temp);
					return;
				} catch (FileSystemException e) {
					if (!WINDOWS || attempt >= 10) {
						throw e;
					}
					try {
						Thread.sleep(100L * (attempt + 1));
					} catch (InterruptedException cancel) {
						interrupted = true;
					}
				}
			}
		} finally {
			if (interrupted) {
				Thread.currentThread().interrupt();
			}
		}
	}

	void Verify(Project p) {
		try {
			Verify(p, null);
		} finally {
			close();
		}
	}

	void Verify(Project p, Predicate<Project> approveEncoding) {
		Verify(p, approveEncoding, null);
	}

	void Verify(Project p, Predicate<Project> approveEncoding, Predicate<Project> approveEclipse) {
		Verify(p, approveEncoding, approveEclipse, null);
	}

	void Verify(Project p, Predicate<Project> approveEncoding, Predicate<Project> approveEclipse, Predicate<Project> approveFactory) {
		Verify(p, approveEncoding, approveEclipse, approveFactory, null, null);
	}

	// 삭제 선택을 바꾸면 이전 비교 결과로는 적용할 수 없음. 같은 원본의 승인한 항목만 다시 사용
	boolean Reverify(Project p, Set<String> selected) {
		if (!options.clean || options.mode != Project.Mode.BUILD || p.clean == null || p.appliedPath != null
				|| !p.checked || p.skipped || !p.Ready() || !p.Evaluate(options.strict)) {
			return false;
		}
		if (p.clean.selected.equals(selected)) {
			return true;
		}
		try {
			p.clean.Validate(selected);
			Apply.CheckUnchanged(p);
			p.eclipse.Check();
		} catch (IOException e) {
			p.verified = false;
			p.verifiedFingerprint = "";
			p.reason = Safe.Error(e);
			return false;
		}
		boolean encoding = p.encodingApproved, libraries = p.eclipseApproved, extensions = p.factoryApproved;
		log.accept(p.name + "  삭제 선택 변경  ·  임시 사본에서 Ant와 Gradle을 다시 빌드합니다.");
		Verify(p, project -> encoding, project -> libraries, project -> extensions, p.clean, new LinkedHashSet<>(selected));
		return p.Ready() && p.clean != null && p.clean.selected.equals(selected);
	}

	private void Verify(Project p, Predicate<Project> approveEncoding, Predicate<Project> approveEclipse, Predicate<Project> approveFactory,
			CleanProject previous, Set<String> selected) {
		p.Reset();
		p.cleanRequested = options.clean;
		p.strict = options.mode == Project.Mode.BUILD && options.strict;
		Path temp = null;
		try {
			if (!p.Analyzed() || p.script.isEmpty()) {
				throw new IOException(p.Review().isEmpty() ? "Gradle 설정 생성 실패. Ant 분석 결과를 확인하세요." : p.Review());
			}
			if (options.clean && (options.mode != Project.Mode.BUILD || p.skipAnt)) {
				throw new IOException("Clean Project는 Ant와 Gradle 빌드 및 비교에 성공한 경우에만 사용할 수 있습니다. 검증을 생략하려면 Clean Project를 해제하세요.");
			}
			if (options.clean) {
				Apply.CheckGradle(p);
			}
			if (p.eclipse.NeedsApproval()) {
				if (approveEclipse == null || !approveEclipse.test(p)) {
					throw new IOException("IDE JAR 사용 미승인");
				}
				Safe.Check();
				p.eclipseApproved = true;
				log.accept(p.name + "  IDE JAR 사용 승인  추가 " + p.eclipse.added.size() + "개 / 복사 " + p.eclipse.libraryCopies + "개");
			}
			if (!p.factory.jars.isEmpty()) {
				if (approveFactory == null || !approveFactory.test(p)) {
					throw new IOException("컴파일러 확장 사용 미승인  → 신뢰할 수 있는 경우에만 다시 변환하고 실행을 허용하세요.");
				}
				Safe.Check();
				p.factoryApproved = true;
				log.accept(p.name + "  컴파일러 확장 경로 승인  " + p.factory.jars.size() + "개");
			}
			p.eclipse.Check();
			if (!p.charset.changes.isEmpty()) {
				if (approveEncoding == null || !approveEncoding.test(p)) {
					throw new IOException("소스 인코딩 변환 미승인");
				}
				Safe.Check();
				p.encodingApproved = true;
				log.accept(p.name + "  소스 인코딩 변환 승인  " + p.charset.Status());
			}
			if (options.mode == Project.Mode.SKIP || p.skipAnt) {
				if (!p.fingerprint.equals(Safe.Snapshot(p.root, null))) {
					throw new IOException("분석 후 원본 변경. 재분석 필요");
				}
				p.ant = p.gradle = "생략";
				p.verifiedFingerprint = p.fingerprint;
				p.skipped = true;
				if (p.skipAnt) {
					p.ant = "실행 제외";
					p.reason = "clean 포함  ·  삭제 작업 없이 Gradle로 강제 전환할 수 있습니다.";
				} else if (!p.warnings.isEmpty()) {
					p.reason = "의존성 확인이 필요합니다. 빌드로 검증하거나 주의사항을 확인하고 강제 전환하세요.";
				}
				return;
			}
			temp = Files.createTempDirectory("AmazingAnt-").toRealPath();
			if (temp.startsWith(p.root)) {
				throw new IOException("프로젝트 외부에 임시 디렉터리 필요");
			}
			Files.createDirectory(temp.resolve("home"));
			Path antDir = temp.resolve("ant"), work = temp.resolve("gradle");
			String snapshot = Safe.Snapshot(p.root, work);
			if (!p.fingerprint.equals(snapshot)) {
				throw new IOException("분석 후 원본 변경. 재분석 필요");
			}
			if (!options.clean) {
				// 원본에 있던 Gradle 설정이나 빌드 결과가 검증에 사용되지 않도록 사본에서만 제거
				for (String name : Arrays.asList("build.gradle", "settings.gradle", "build.gradle.kts", "settings.gradle.kts",
						"build.gradle.dcl", "settings.gradle.dcl", "buildSrc", "gradle", "gradle.properties", "build-gradle")) {
					Safe.RemoveTree(Safe.Local(work, name));
				}
			}
			// 적용 후와 동일하게 Gradle 사본의 소스를 먼저 변환하고 JAR에도 변환된 소스를 포함
			p.eclipse.Prepare(p, work);
			p.charset.ConvertCopy(p, work);
			if (options.clean) {
				CleanProject.CheckWorkspace(p, work);
			} else {
				Apply.Write(work, p);
			}
			if (!snapshot.equals(Safe.Snapshot(p.root, antDir))) {
				throw new IOException("사본 생성 중 원본 변경");
			}
			Path jar = Safe.Local(antDir, p.jar);
			Path classes = Safe.Local(antDir, p.classes);
			log.accept(p.name + "  Ant 빌드");
			try {
				// 이전 빌드 결과는 사본에서만 지우고 mkdir 없이 javac를 호출하는 경우에도 빈 출력 폴더를 준비
				if (Files.isDirectory(classes, LinkOption.NOFOLLOW_LINKS)) {
					Safe.RemoveTree(classes);
				}
				Files.createDirectories(classes);
				Files.deleteIfExists(jar);
				p.eclipse.Prepare(p, antDir);
				p.charset.PrepareAnt(p, antDir);
				Run(true, antDir, p);
				if (!Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS)) {
					throw new IOException("Ant 결과물 누락");
				}
				p.ant = "성공";
			} catch (IOException e) {
				p.ant = "실패";
				p.antFailure = Safe.Error(e);
				p.antLog += "\n" + p.antFailure;
				throw new IOException("Ant 빌드 실패  " + p.antFailure, e);
			}
			if (options.clean) {
				p.clean = CleanProject.Prepare(p, work, previous, selected, jar);
				// 이전 출력 보존을 선택해도 검증은 사본에서 과거 결과 없이 새로 빌드
				Safe.RemoveTree(Safe.Local(work, "build-gradle"));
				log.accept(p.name + "  " + p.clean.Summary() + "  ·  임시 사본에만 반영");
			}
			log.accept(p.name + "  Gradle Offline 빌드");
			Path generated = work.resolve("build-gradle/libs").resolve(Paths.get(p.jar).getFileName());
			try {
				Run(false, work, p);
				if (!Files.isRegularFile(generated)) {
					throw new IOException("Gradle 결과물 누락");
				}
				p.gradle = "성공";
			} catch (IOException e) {
				p.gradle = "실패";
				p.gradleFailure = Safe.Error(e);
				p.gradleLog += "\n" + p.gradleFailure;
				throw e;
			}
			p.eclipse.Check();
			p.result = Comparison.Compare(jar, generated, p.charset);
			CheckClasspath(p, antDir);
			if (!snapshot.equals(Safe.Snapshot(p.root, null))) {
				p.result = null;
				throw new IOException("검증 도중 원본 변경");
			}
			p.verifiedFingerprint = snapshot;
			p.Evaluate(options.strict);
		} catch (CancellationException e) {
			p.reason = "취소";
			throw e;
		} catch (IOException | RuntimeException e) {
			p.reason = Safe.Error(e);
			if (p.ant.equals("실패") || p.gradle.equals("실패")) {
				// 일반 전환에서만 원본과 승인된 외부 파일을 확인한 뒤 강제 전환을 허용
				try {
					p.eclipse.Check();
					Apply.CheckUnchanged(p);
					if (!options.clean) {
						p.verifiedFingerprint = p.fingerprint;
					}
					p.reason += "  → " + (p.ant.equals("실패") ? "Ant" : "Gradle") + " 로그를 확인하세요.";
				} catch (IOException changed) {
					p.reason = Safe.Error(changed);
				}
			}
		} finally {
			if (temp != null) {
				try {
					RemoveWorkspace(temp);
				} catch (IOException e) {
					log.accept("임시 디렉터리 정리 확인 필요 " + temp + " " + Safe.Error(e));
				}
			}
		}
	}
}
