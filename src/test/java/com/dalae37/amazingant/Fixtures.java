package com.dalae37.amazingant;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.tools.ToolProvider;

import static com.dalae37.amazingant.UnitChecks.Write;

final class Fixtures {
	// 배포 파일과 별도로 테스트용 임시 디렉터리에 Ant 프로젝트 생성
	static void Create(Path root) throws IOException {
		Create(root.resolve("hello"), root.resolve("second"));
	}

	static void SourceJar(Path root) throws IOException {
		// IDE에서 만든 bin을 전제로 javac 앞에 mkdir이 없는 프로젝트
		Write(root.resolve("build.xml"), "<project name=\"source-jar\" default=\"jar\">\n"
				+ "\t<property name=\"classes.dir\" value=\"bin\"/>\n"
				+ "\t<target name=\"compile\">\n"
				+ "\t\t<javac srcdir=\"src\" destdir=\"${classes.dir}\" encoding=\"UTF-8\" includeantruntime=\"false\"/>\n"
				+ "\t</target>\n"
				+ "\t<target name=\"jar\" depends=\"compile\">\n"
				+ "\t\t<jar destfile=\"jar/app.jar\">\n"
				+ "\t\t\t<fileset dir=\"${classes.dir}\" includes=\"**/*.class\"/>\n"
				+ "\t\t\t<fileset dir=\"src\"><include name=\"**/*.java\"/></fileset>\n"
				+ "\t\t\t<manifest>\n"
				+ "\t\t\t\t<attribute name=\"Main-Class\" value=\"Version\"/>\n"
				+ "\t\t\t\t<attribute name=\"Class-Path\" value=\"runtime.jar\"/>\n"
				+ "\t\t\t</manifest>\n"
				+ "\t\t</jar>\n"
				+ "\t</target>\n"
				+ "\t<target name=\"clean\"><delete dir=\"bin\"/></target>\n"
				+ "</project>\n");
		Write(root.resolve("src/Version.java"), "public class Version { public static void main(String[] args) {} }\n");
		Write(root.resolve("src/demo/Helper.java"), "package demo; public class Helper {}\n");
		Write(root.resolve("src/other.txt"), "excluded\n");
	}

	static Path Legacy(Path file, String encoding) throws IOException {
		Files.createDirectories(file.getParent());
		String text = "public class Legacy { public static String name = \"가나다\"; }\r\n";
		return Files.write(file, text.getBytes(Charset.forName(encoding)));
	}

	// 외부 도구 없이 테스트용 프로세서를 만들고 컴파일 시 전달된 설정을 생성 클래스에 반영
	static Path Processor(Path scratch) throws IOException {
		return Processor(scratch, false);
	}

	static Path Processor(Path scratch, boolean helper) throws IOException {
		Path source = Write(scratch.resolve("Generator.java"), "package fixture;\n"
				+ "import javax.annotation.processing.*;\n"
				+ "import javax.lang.model.SourceVersion;\n"
				+ "import javax.lang.model.element.TypeElement;\n"
				+ "import java.io.*;\n"
				+ "import java.util.Set;\n"
				+ "@SupportedAnnotationTypes(\"*\") @SupportedOptions(\"demoFlag\")\n"
				+ "public class Generator extends AbstractProcessor {\n"
				+ "\tprivate boolean generated;\n"
				+ "\tpublic SourceVersion getSupportedSourceVersion() { return SourceVersion.latestSupported(); }\n"
				+ "\tpublic boolean process(Set<? extends TypeElement> types, RoundEnvironment round) {\n"
				+ "\t\tif (generated || round.processingOver()) return false;\n"
				+ "\t\tgenerated = true;\n"
				+ (helper ? "\t\ttry { Class.forName(\"support.Answer\"); } catch (ClassNotFoundException e) { throw new IllegalStateException(e); }\n" : "")
				+ "\t\tint value = \"ok\".equals(processingEnv.getOptions().get(\"demoFlag\")) ? 37 : 0;\n"
				+ "\t\ttry (Writer out = processingEnv.getFiler().createSourceFile(\"generated.Answer\").openWriter()) {\n"
				+ "\t\t\tout.write(\"package generated; public class Answer { public static int value() { return \" + value + \"; } }\");\n"
				+ "\t\t} catch (IOException e) { throw new UncheckedIOException(e); }\n"
				+ "\t\treturn false;\n"
				+ "\t}\n"
				+ "}\n");
		if (ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", scratch.toString(), source.toString()) != 0) {
			throw new IOException("테스트용 애너테이션 프로세서 컴파일 실패");
		}
		Map<String, byte[]> entries = new LinkedHashMap<>();
		entries.put("fixture/Generator.class", Safe.Read(scratch.resolve("fixture/Generator.class")));
		entries.put("META-INF/services/javax.annotation.processing.Processor", "fixture.Generator\n".getBytes(StandardCharsets.UTF_8));
		return UnitChecks.Jar(scratch.resolve("generator.jar"), entries, false);
	}

	static void Create(Path hello, Path second) throws IOException {
		Write(hello.resolve("build.xml"), "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
				+ "<project name=\"hello\" default=\"jar\" basedir=\".\">\n"
				+ "\t<property file=\"build.properties\"/>\n"
				+ "\t<import file=\"config/compile.xml\"/>\n"
				+ "\t<target name=\"jar\" depends=\"compile\">\n"
				+ "\t\t<copy todir=\"${classes}/config\">\n"
				+ "\t\t\t<fileset dir=\"resources\" includes=\"**/*.txt\" excludes=\"private*\"/>\n"
				+ "\t\t</copy>\n"
				+ "\t\t<jar destfile=\"dist/${app}.jar\" basedir=\"${classes}\">\n"
				+ "\t\t\t<manifest>\n"
				+ "\t\t\t\t<attribute name=\"Main-Class\" value=\"demo.Hello\"/>\n"
				+ "\t\t\t\t<attribute name=\"Implementation-Version\" value=\"1.0\"/>\n"
				+ "\t\t\t</manifest>\n"
				+ "\t\t</jar>\n"
				+ "\t</target>\n"
				+ "</project>\n");
		Write(hello.resolve("build.properties"), "app=hello\n"
				+ "output=build\n"
				+ "classes=${output}/classes\n");
		Write(hello.resolve("config/compile.xml"), "<project name=\"common\">\n"
				+ "\t<target name=\"compile\">\n"
				+ "\t\t<mkdir dir=\"${classes}\"/>\n"
				+ "\t\t<javac srcdir=\"src\" destdir=\"${classes}\" encoding=\"UTF-8\" debug=\"true\"\n"
				+ "\t\t\t\tsource=\"1.8\" target=\"1.8\" includeantruntime=\"false\">\n"
				+ "\t\t\t<include name=\"**/*.java\"/>\n"
				+ "\t\t\t<compilerarg value=\"-parameters\"/>\n"
				+ "\t\t</javac>\n"
				+ "\t</target>\n"
				+ "</project>\n");
		Write(hello.resolve("src/demo/Hello.java"), "package demo;\n"
				+ "\n"
				+ "public class Hello {\n"
				+ "\tpublic static void main(String[] args) {\n"
				+ "\t\tSystem.out.println(\"안녕하세요.\");\n"
				+ "\t}\n"
				+ "}\n");
		Write(hello.resolve("resources/message.txt"), "AmazingAnt\n");
		Write(hello.resolve("resources/private.txt"), "excluded\n");

		Write(second.resolve("build.xml"), "<project name=\"second\" default=\"package\">\n"
				+ "\t<target name=\"package\">\n"
				+ "\t\t<mkdir dir=\"build/classes\"/>\n"
				+ "\t\t<javac srcdir=\"src\" destdir=\"build/classes\" release=\"11\" encoding=\"UTF-8\" includeantruntime=\"false\"/>\n"
				+ "\t\t<jar destfile=\"dist/second.jar\">\n"
				+ "\t\t\t<fileset dir=\"build/classes\"/>\n"
				+ "\t\t</jar>\n"
				+ "\t</target>\n"
				+ "</project>\n");
		Write(second.resolve("src/demo/Second.java"), "package demo;\n"
				+ "\n"
				+ "public class Second {\n"
				+ "\tpublic int Number() {\n"
				+ "\t\treturn 2;\n"
				+ "\t}\n"
				+ "}\n");
	}
}
