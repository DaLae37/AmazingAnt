package com.dalae37.amazingant;

import java.nio.file.*;
import java.util.*;

final class Project {
	static final String NEEDS_VERIFICATION = "보류 (선택 및 변환 필요)";

	enum Mode {
		BUILD("Ant와 Gradle 빌드 후 비교"),
		SKIP("검증 안 함");
		final String label;
		Mode(String label) {
			this.label = label;
		}
		public String toString() {
			return label;
		}
	}

	static final class Options {
		String jdk = System.getProperty("java.home"), ant = "", gradle = "", target = "";
		int timeout = 300;
		boolean strict;
		Mode mode = Mode.BUILD;
		final Map<String, String> encodings = new HashMap<>();

		Options() {
			Path home = Paths.get(jdk);
			if (home.endsWith("jre") && home.getParent() != null) {
				jdk = home.getParent().toString();
			}
		}
	}

	static final class Files {
		final String dir;
		final List<String> includes = new ArrayList<>(), excludes = new ArrayList<>();
		String into = "";
		Files(String dir) {
			this.dir = dir;
		}
		public String toString() {
			return dir + "  포함 " + includes + "  제외 " + excludes + (into.isEmpty() ? "" : "  → " + into);
		}
	}

	final Path root;
	String name, target = "", classes = "", jar = "", encoding = "", source = "", level = "", release = "";
	boolean debug, fork, deprecation, nowarn, compress = true;
	String debugLevel = "", script = "", settings = "", fingerprint = "";
	final List<String> notes = new ArrayList<>(), review = new ArrayList<>(), args = new ArrayList<>();
	final List<Files> sources = new ArrayList<>(), resources = new ArrayList<>(), contents = new ArrayList<>();
	final Set<String> classpath = new LinkedHashSet<>();
	final EclipseClasspath eclipse = new EclipseClasspath();
	final EclipseFactory factory = new EclipseFactory();
	final EclipseLaunch launch = new EclipseLaunch();
	final Set<String> antFiles = new LinkedHashSet<>();
	final Set<String> eclipseFiles = new LinkedHashSet<>();
	final Map<String, String> manifest = new LinkedHashMap<>();
	final List<Libraries.Library> libraries = new ArrayList<>();
	final List<String> conflicts = new ArrayList<>();

	String compileFile;
	int compileIndex;
	SourceEncoding charset = new SourceEncoding("", "");
	boolean checked = true, skipped, verified, strict, encodingApproved, eclipseApproved, factoryApproved;
	Path appliedPath, backupPath;
	String ant = "대기", gradle = "대기", applied = "대기", reason = "";
	String antLog = "", gradleLog = "", antFailure = "", gradleFailure = "", verifiedFingerprint = "";
	Comparison.Result result;

	Project(Path root) {
		this.root = root;
		name = root.getFileName().toString();
	}

	boolean Analyzed() {
		return review.isEmpty() && charset.errors.isEmpty();
	}

	boolean Ready() {
		return (skipped || verified) && !verifiedFingerprint.isEmpty() && Analyzed()
				&& (charset.changes.isEmpty() || encodingApproved) && Approved();
	}

	boolean Approved() {
		return (!eclipse.NeedsApproval() || eclipseApproved) && (factory.jars.isEmpty() || factoryApproved);
	}

	String Analysis() {
		return Analyzed() ? "분석 완료" : "수동 검토";
	}

	String Status() {
		if (skipped) {
			return "검증 안 함";
		}
		Comparison.Result comparison = result;
		return comparison != null ? comparison.Status() : reason.isEmpty() ? "대기" : "검증 불가";
	}

	String ApplyDetail() {
		return applied + (appliedPath == null ? "" : "  " + appliedPath)
				+ (backupPath == null ? "" : "  / Ant 백업  " + backupPath);
	}

	// 빌드와 원본 확인까지 끝난 비교 결과에만 현재 검증 기준을 적용
	boolean Evaluate(boolean strict) {
		if (result == null || verifiedFingerprint.isEmpty() || !Analyzed() || skipped) {
			return false;
		}
		this.strict = strict;
		verified = result.Success(strict);
		if (verified) {
			reason = "";
			if (NEEDS_VERIFICATION.equals(applied)) {
				applied = "대기";
			}
		} else {
			reason = result.types.isEmpty() ? "엄격 검증 실패 (SHA-256 다름)" : result.Status();
		}
		return verified;
	}

	void Reset() {
		verified = skipped = encodingApproved = eclipseApproved = factoryApproved = strict = false;
		result = null;
		reason = antLog = gradleLog = antFailure = gradleFailure = verifiedFingerprint = "";
		ant = gradle = "대기";
		if (!"적용 완료".equals(applied)) {
			applied = "대기";
		}
	}

	String Summary() {
		StringJoiner eclipseInfo = new StringJoiner("\n", "\n", "").setEmptyValue("");
		for (String info : Arrays.asList(eclipse.Summary(), factory.Summary(), launch.Summary())) {
			if (!info.isEmpty()) {
				eclipseInfo.add(info);
			}
		}
		return root + "\nTarget  " + target + "\nJAR  " + jar + "\n컴파일 출력  " + classes
				+ "\n소스  " + sources + "\nsource / target / release  " + source + " / " + level + " / " + release
				+ "\ndebug / debuglevel / fork  " + debug + " / " + debugLevel + " / " + fork
				+ "\ndeprecation / nowarn  " + deprecation + " / " + nowarn
				+ "\nAnt 인코딩  " + (encoding.isEmpty() ? "미지정" : encoding) + "\n컴파일 인코딩  " + charset.target
				+ "\n컴파일러 인수  " + args + "\n클래스패스  " + classpath
				+ eclipseInfo
				+ "\n리소스  " + resources + "\nJAR 내용  " + contents + "\nManifest  " + manifest
				+ "\n\n" + String.join("\n", notes) + "\n" + String.join("\n", review);
	}
}
