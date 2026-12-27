package com.dalae37.amazingant;

import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;

final class GradleGenerator {
	private static String Quote(String s) {
		return "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r") + "'";
	}

	private static String Values(Collection<String> list) {
		return list.stream().map(GradleGenerator::Quote).collect(Collectors.joining(", "));
	}

	private static void Patterns(StringBuilder out, Project.Files files, String indent) {
		for (String pattern : files.includes) {
			out.append(indent).append("include ").append(Quote(pattern)).append("\n");
		}
		for (String pattern : files.excludes) {
			out.append(indent).append("exclude ").append(Quote(pattern)).append("\n");
		}
	}

	private static void From(StringBuilder out, Project.Files files) {
		out.append("\tfrom(").append(Quote(files.dir)).append(") {\n");
		Patterns(out, files, "\t\t");
		if (!files.into.isEmpty()) {
			out.append("\t\tinto ").append(Quote(files.into)).append("\n");
		}
		out.append("\t}\n");
	}

	static void Generate(Project p) {
		p.settings = "rootProject.name = " + Quote(p.name) + "\n";
		StringBuilder out = new StringBuilder("plugins {\n\tid 'java'\n}\n\n");
		out.append("layout.buildDirectory = layout.projectDirectory.dir('build-gradle')\n\n");
		out.append("sourceSets.main {\n\tjava {\n\t\tsrcDirs = [");
		out.append(Values(p.sources.stream().map(f -> f.dir).collect(Collectors.toList()))).append("]\n");
		Patterns(out, p.sources.get(0), "\t\t");
		// Ant에서 복사하지 않은 파일이 Gradle 기본 리소스 경로를 통해 포함되지 않도록 초기화
		out.append("\t}\n\tresources.srcDirs = []\n}\n\n");
		if (!p.classpath.isEmpty()) {
			out.append("dependencies {\n\timplementation files(").append(Values(p.classpath)).append(")\n}\n\n");
		}
		out.append("compileJava {\n");
		if (!p.release.isEmpty()) {
			out.append("\toptions.release = ").append(Quote(p.release)).append(".toInteger()\n");
		} else {
			if (!p.source.isEmpty()) {
				out.append("\tsourceCompatibility = ").append(Quote(p.source)).append("\n");
			}
			if (!p.level.isEmpty()) {
				out.append("\ttargetCompatibility = ").append(Quote(p.level)).append("\n");
			}
		}
		if (!p.encoding.isEmpty()) {
			out.append("\toptions.encoding = ").append(Quote(p.encoding)).append("\n");
		}
		out.append("\toptions.debug = ").append(p.debug).append("\n");
		if (p.debug && !p.debugLevel.isEmpty()) {
			out.append("\toptions.debugOptions.debugLevel = ").append(Quote(p.debugLevel)).append("\n");
		}
		if (p.fork) {
			out.append("\toptions.fork = true\n");
		}
		if (p.deprecation) {
			out.append("\toptions.deprecation = true\n");
		}
		if (p.nowarn) {
			out.append("\toptions.warnings = false\n");
		}
		if (!p.args.isEmpty()) {
			out.append("\toptions.compilerArgs += [").append(Values(p.args)).append("]\n");
		}
		out.append("}\n\n");
		if (!p.resources.isEmpty()) {
			out.append("processResources {\n");
			for (Project.Files files : p.resources) {
				From(out, files);
			}
			out.append("}\n\n");
		}
		out.append("jar {\n\tarchiveFileName = ").append(Quote(Paths.get(p.jar).getFileName().toString())).append("\n");
		if (!p.compress) {
			out.append("\tentryCompression = ZipEntryCompression.STORED\n");
		}
		for (Project.Files files : p.contents) {
			// Gradle의 jar 작업에 컴파일 결과가 이미 포함되므로 클래스 출력 경로는 포함 및 제외 조건만 적용
			if (files.dir.equals(p.classes)) {
				Patterns(out, files, "\t");
			} else {
				From(out, files);
			}
		}
		if (!p.manifest.isEmpty()) {
			out.append("\tmanifest {\n");
			p.manifest.forEach((k, v) -> out.append("\t\tattributes ").append(Quote(k)).append(": ").append(Quote(v)).append("\n"));
			out.append("\t}\n");
		}
		p.script = out.append("}\n").toString();
	}
}
