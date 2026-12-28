package com.dalae37.amazingant;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;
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

	private List<String> Tool(boolean ant, Path work, Project p) throws IOException {
		Path jdk = Paths.get(options.jdk).toRealPath();
		if (!Files.isRegularFile(jdk.resolve(WINDOWS ? "bin/javac.exe" : "bin/javac"))) {
			throw new IOException("JDK 설치 경로 확인 필요");
		}
		Path java = jdk.resolve(WINDOWS ? "bin/java.exe" : "bin/java");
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
					"-Dorg.gradle.java.installations.auto-download=false", "--init-script", init.toString(), "jar");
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
		Safe.Check();
		ProcessBuilder builder = new ProcessBuilder(Tool(ant, work, p)).directory(work.toFile()).redirectErrorStream(true);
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
		p.result.classpath = "Ant 명시 " + expected + " / Ant 실행 " + (next ? ant : "확인 불가") + " / Gradle 실행 " + gradle;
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

	void Verify(Project p, Function<Project, Path> chooseReference) {
		p.Reset();
		p.strict = options.strict;
		Path temp = null;
		try {
			if (!p.review.isEmpty() || p.script.isEmpty()) {
				throw new IOException("수동 검토 필요 " + p.review);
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
			// 원본에 있던 Gradle 설정이나 빌드 결과가 검증에 사용되지 않도록 사본에서만 제거
			for (String name : Arrays.asList("build.gradle", "settings.gradle", "build.gradle.kts", "settings.gradle.kts",
					"build.gradle.dcl", "settings.gradle.dcl", "buildSrc", "gradle", "gradle.properties", "build-gradle")) {
				Safe.RemoveTree(Safe.Local(work, name));
			}
			Apply.Write(work, p);
			Path baseline = null;
			if (options.mode == Project.Mode.BUILD) {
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
					Run(true, antDir, p);
					if (!Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS)) {
						throw new IOException("Ant 결과물 누락");
					}
					baseline = jar;
					p.ant = "성공";
				} catch (IOException e) {
					p.ant = "실패";
					p.antFailure = Safe.Error(e);
					p.antLog += "\n" + p.antFailure;
					log.accept("Ant 실패  " + Safe.Error(e));
				}
			}
			if (baseline == null) {
				if (p.reference == null && chooseReference != null) {
					Safe.Check();
					Path selected = chooseReference.apply(p);
					Safe.Check();
					if (selected != null) {
						Workflow.Reference(p, selected, "직접 지정");
					}
				}
				if (p.reference == null) {
					throw new IOException("기존 Ant JAR 미지정. 프로젝트를 우클릭해 기존 JAR을 지정한 후 다시 검증하세요.");
				}
				p.existing = true;
				p.ant = p.ant.equals("실패") ? "실패 → 기존 JAR" : "기존 JAR 사용";
				baseline = p.reference;
				if (!Files.isRegularFile(baseline, LinkOption.NOFOLLOW_LINKS) || Files.size(baseline) > 512L * Safe.MB) {
					throw new IOException("기존 Ant JAR 경로 또는 크기 확인 필요");
				}
				p.referenceHash = Safe.Hash(baseline);
				log.accept("기존 Ant JAR 사용  " + baseline);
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
			p.result = Comparison.Compare(baseline, generated);
			// 기존 JAR만으로는 당시 javac에 전달한 클래스패스를 확인할 수 없음
			if (!p.existing) {
				CheckClasspath(p, antDir);
			}
			// 빌드 도중 원본이나 기준 JAR이 변경된 경우 비교 결과를 적용에 사용하지 않음
			if (!snapshot.equals(Safe.Snapshot(p.root, null)) || p.existing && !p.referenceHash.equals(p.result.left)) {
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
