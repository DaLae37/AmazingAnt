package com.dalae37.amazingant;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import javax.tools.ToolProvider;

import static com.dalae37.amazingant.IntegrationChecks.Check;
import static com.dalae37.amazingant.UnitChecks.Write;

// 외부 프로젝트를 실행하지 않고 여기서 생성한 테스트용 프로그램만 별도 JVM에서 실행
final class CleanRuntimeChecks {
	private static final String TEMPLATE = "work/layout.tmp", CURSOR = "work/position.temp";
	private static final String LOG = "work/orders.TMP", PLUGIN = "plugins/acme/Provider.class";
	private static final String ANT = "dist/libs/app.jar", GRADLE = "build-gradle/libs/app.jar";

	private static String Read(Path path) throws IOException {
		return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
	}

	private static void ExternalClass(Path output, String name) throws IOException {
		// 배포자가 제공한 클래스. 프로젝트 소스와 컴파일 클래스패스에는 포함하지 않음
		Path java = Write(output.getParent().getParent().resolve("vendor/" + name + ".java"),
				"package acme; public class " + name + " { public static String id() { return \"loaded\"; } }\n");
		Files.createDirectories(output);
		int status = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", output.toString(), java.toString());
		Check(status == 0, name);
	}

	private static Project Analyze(Path root) throws IOException {
		Project p = AntAnalyzer.Analyze(root, "jar");
		Check(p.Analyzed() && !p.script.isEmpty() && p.classpath.isEmpty(), p.Review());
		return p;
	}

	private static Project Create(Path parent, Builds builds, boolean pinned) throws Exception {
		Path root = Files.createDirectories(parent.resolve("client"));
		Files.createDirectories(root.resolve("work"));
		Write(root.resolve("build.xml"), "<project name='client' default='jar'>\n"
				+ "<target name='jar'><mkdir dir='bin'/><mkdir dir='dist/libs'/>\n"
				+ "<javac srcdir='src' destdir='bin' encoding='UTF-8' includeantruntime='false'/>\n"
				+ "<jar destfile='" + ANT + "' basedir='bin'><manifest><attribute name='Main-Class' value='Main'/>\n"
				+ (pinned ? "" : "<attribute name='Class-Path' value='../../plugins/'/>\n")
				+ "</manifest></jar></target></project>\n");
		Write(root.resolve("src/Main.java"), "import java.nio.file.*;\n"
				+ "public class Main { public static void main(String[] args) throws Exception {\n"
				+ "  if (args[0].equals(\"template\")) System.out.println(Files.readAllLines(Paths.get(\"layout.tmp\")).get(0));\n"
				+ "  else if (args[0].equals(\"cursor\")) { Path p = Paths.get(\"position.temp\");\n"
				+ "    System.out.println(Files.exists(p) ? Files.readAllLines(p).get(0) : \"0\"); }\n"
				+ "  else System.out.println(Class.forName(\"acme.\" + args[0]).getMethod(\"id\").invoke(null));\n"
				+ "} }\n");
		if (pinned) {
			ExternalClass(root.resolve("bin"), "Legacy");
		} else {
			ExternalClass(root.resolve("plugins"), "Provider");
			Write(root.resolve(TEMPLATE), "invoice");
			Write(root.resolve(CURSOR), "47");
			Write(root.resolve(LOG), "A");
			Write(root.resolve("Client.launch"), "<launchConfiguration type='org.eclipse.jdt.launching.localJavaApplication'>"
					+ "<stringAttribute key='org.eclipse.jdt.launching.MAIN_TYPE' value='Main'/>"
					+ "<stringAttribute key='org.eclipse.jdt.launching.WORKING_DIRECTORY' value='work'/></launchConfiguration>");
		}
		// 기존 Ant 프로젝트 자체에서 빌드. AmazingAnt가 검증용 사본에서 새로 만드는 Ant JAR과 구분
		builds.Run(true, root, Analyze(root));
		Project p = Analyze(root);
		Check(pinned || p.launch.Directories().contains("work"), "작업 폴더 누락");
		return p;
	}

	// JVM을 매번 새로 시작해 클래스 캐시나 테스트 클래스패스의 영향을 배제함
	private static void Probe(Path root, String jar, String mode, String expected) throws Exception {
		Path file = Files.createTempFile(root.getParent(), "run-", ".log");
		String java = Paths.get(new Project.Options().jdk, "bin", File.separatorChar == '\\' ? "java.exe" : "java").toString();
		ProcessBuilder builder = new ProcessBuilder(java, "-jar", root.resolve(jar).toString(), mode);
		for (String key : Arrays.asList("CLASSPATH", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
			builder.environment().remove(key);
		}
		Process proc = builder.directory(root.resolve("work").toFile()).redirectErrorStream(true).redirectOutput(file.toFile()).start();
		try {
			Check(proc.waitFor(20, TimeUnit.SECONDS), "실행 시간 초과");
			String output = Read(file);
			Check(proc.exitValue() == 0 && output.equals(expected), mode + " exit=" + proc.exitValue() + " " + output);
		} finally {
			if (proc.isAlive()) {
				proc.destroyForcibly();
			}
		}
	}

	private static void Runtime(Path parent, Builds builds) throws Exception {
		Project p = Create(parent, builds, false);
		Path root = p.root;
		Probe(root, ANT, "template", "invoice");
		Probe(root, ANT, "cursor", "47");
		Probe(root, ANT, "Provider", "loaded");
		builds.Verify(p, null);
		Check(p.verified && p.Ready() && p.result.Success(false), p.reason + "\n" + p.antLog + "\n" + p.gradleLog);
		Check(p.clean.selected.contains("bin/Main.class"), "재생성된 클래스 누락");
		for (String name : Arrays.asList(TEMPLATE, CURSOR, LOG, PLUGIN)) {
			Check(!p.clean.selected.contains(name) && p.clean.entries.get(name).individual, name);
		}
		// 쓰기 핸들을 열고 전환한 다음 같은 핸들에 추가한 자료도 현재 경로에서 읽을 수 있어야 함
		try (FileChannel channel = FileChannel.open(root.resolve(LOG), StandardOpenOption.APPEND)) {
			Apply.Run(p, false, false, true);
			Check(root.equals(p.appliedPath), p.ApplyDetail());
			Check(p.fingerprint.equals(Safe.Snapshot(p.backupPath, null)), "백업 불일치");
			Check(channel.write(ByteBuffer.wrap(new byte[] {'B'})) == 1, "추가 기록");
			channel.force(true);
		}
		Check(Read(root.resolve(LOG)).equals("AB") && Read(p.backupPath.resolve(LOG)).equals("A"), "전환 후 기록 유실");
		builds.Run(false, root, p);
		Comparison.Result compared = Comparison.Compare(p.backupPath.resolve(ANT), root.resolve(GRADLE));
		Check(compared.Success(false), compared.Summary());
		Probe(root, GRADLE, "template", "invoice");
		Probe(root, GRADLE, "cursor", "47");
		Probe(root, GRADLE, "Provider", "loaded");
		System.out.println("전환 후 외부 양식, 처리 위치, 동적 클래스 로딩 및 열린 파일 추가 기록 통과");
	}

	private static void Precompiled(Path parent, Builds builds) throws Exception {
		Project p = Create(parent, builds, true);
		Path root = p.root;
		Probe(root, ANT, "Legacy", "loaded");
		Check(Archive.Read(root.resolve(ANT), false).files.containsKey("acme/Legacy.class"), "기존 Ant JAR");
		builds.Verify(p, null);
		Check(!p.verified && !p.Ready() && !p.Forceable() && p.reason.contains("acme/Legacy.class"), p.reason);
		Apply.Run(p, false, false, true);
		Check(p.appliedPath == null && p.backupPath == null && p.fingerprint.equals(Safe.Snapshot(root, null)), p.ApplyDetail());
		System.out.println("기존 Ant JAR에만 포함된 공급 클래스 누락 시 적용 차단 및 원본 유지 통과");
	}

	static void Run(Path parent, Builds builds) throws Exception {
		Runtime(parent.resolve("outside"), builds);
		Precompiled(parent.resolve("precompiled"), builds);
	}
}
