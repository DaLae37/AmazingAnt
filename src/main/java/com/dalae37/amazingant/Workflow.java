package com.dalae37.amazingant;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

final class Workflow {
	interface Progress {
		void Update(String label, int index, int total, boolean success);
	}

	static List<Project> Analyze(Path base, String target, Consumer<String> log) throws IOException {
		return Analyze(base, target, Collections.emptyMap(), log, (label, index, total, success) -> {});
	}

	static List<Project> Analyze(Path base, String target, Map<String, String> encodings, Consumer<String> log, Progress progress) throws IOException {
		List<Project> projects = new ArrayList<>();
		List<Path> roots = AntAnalyzer.Discover(base);
		for (Path dir : roots) {
			Safe.Check();
			log.accept("분석  " + dir);
			Project p = AntAnalyzer.Analyze(dir, target, encodings);
			projects.add(p);
			progress.Update(p.name, projects.size(), roots.size(), p.Analyzed());
			log.accept(p.name + "  " + (p.Analyzed() ? p.Analysis() : p.Review()));
			if (!p.warnings.isEmpty()) {
				log.accept(p.Warning());
			}
			if (p.review.isEmpty()) {
				log.accept(p.name + "  " + p.charset.Status());
			}
		}
		Libraries.Conflicts(projects);
		return projects;
	}
}
