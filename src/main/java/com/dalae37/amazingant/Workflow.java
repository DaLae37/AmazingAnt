package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

final class Workflow {
	interface Progress {
		void Update(String label, int index, int total, boolean success);
	}

	static List<Project> Analyze(Path base, String target, Path existing, Consumer<String> log) throws IOException {
		return Analyze(base, target, existing, log, (label, index, total, success) -> {});
	}

	static List<Project> Analyze(Path base, String target, Path existing, Consumer<String> log, Progress progress) throws IOException {
		List<Project> projects = new ArrayList<>();
		List<Path> roots = AntAnalyzer.Discover(base);
		for (Path dir : roots) {
			Safe.Check();
			log.accept("분석  " + dir);
			Project p = AntAnalyzer.Analyze(dir, target);
			projects.add(p);
			progress.Update(p.name, projects.size(), roots.size(), p.review.isEmpty());
			log.accept(p.name + "  " + p.Analysis() + "  " + String.join(", ", p.review));
		}
		Libraries.Conflicts(projects);
		MapReferences(projects, existing);
		return projects;
	}

	static void MapReferences(List<Project> projects, Path directory) throws IOException {
		Connect(projects, directory, FindReferences(directory), false);
	}

	static Map<String, List<Path>> FindReferences(Path directory) throws IOException {
		Map<String, List<Path>> candidates = new HashMap<>();
		if (directory != null) {
			if (!Files.isDirectory(directory)) {
				throw new IOException("기존 Ant 결과물 디렉터리를 확인하세요.");
			}
			try (Stream<Path> stream = Files.walk(directory)) {
				stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
						.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
						.forEach(p -> {
							Safe.Check();
							candidates.computeIfAbsent(p.getFileName().toString(), k -> new ArrayList<>()).add(p);
						});
			}
		}
		return candidates;
	}

	static void Connect(List<Project> projects, Path directory, Map<String, List<Path>> candidates, boolean keepManual) {
		Map<String, Integer> counts = new HashMap<>();
		for (Project p : projects) {
			counts.merge(Paths.get(p.jar).getFileName().toString(), 1, Integer::sum);
		}
		for (Project p : projects) {
			if (p.appliedPath != null || keepManual && "직접 지정".equals(p.mapping)) {
				continue;
			}
			String file = Paths.get(p.jar).getFileName().toString();
			List<Path> paths = candidates.getOrDefault(file, Collections.emptyList());
			// 같은 파일명을 사용하는 프로젝트와 기존 JAR이 각각 하나인 경우에만 자동 연결
			Path match = paths.size() == 1 && counts.get(file) == 1 ? paths.get(0) : null;
			Reference(p, match, directory == null ? "미지정" : match != null ? "자동 연결" : paths.isEmpty() ? "없음" : "중복 · 직접 지정");
		}
	}

	static void Reference(Project p, Path reference, String mapping) {
		// 기준 JAR을 바꿔도 Ant를 직접 빌드해서 검증한 결과는 유지
		if (!Objects.equals(p.reference, reference) && p.existing) {
			p.Reset();
		}
		p.reference = reference;
		p.mapping = mapping;
	}
}
