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
		boolean strict, clean;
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
	final Set<Path> sharedJars = new HashSet<>();
	final EclipseClasspath eclipse = new EclipseClasspath();
	final List<String> warnings = new ArrayList<>();
	final Map<String, Guidance> guidance = new LinkedHashMap<>();
	final Map<String, String> libraryLocations = new LinkedHashMap<>();
	final IdeLibraries ide = new IdeLibraries();
	boolean forced, skipAnt;
	final EclipseJUnit junit = new EclipseJUnit();
	final JarDependencies dependencies = new JarDependencies();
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
	// Ant 빌드가 실패하면 정리 목록 생성 전이라도 선택한 검증 방식을 유지
	boolean cleanRequested;
	CleanProject clean;

	Project(Path root) {
		this.root = root;
		name = root.getFileName().toString();
	}

	// 화면과 보고서에 같은 위치, 원인, 조치를 표시하고 IDE 설정값은 한 줄씩 가림 처리
	static final class Guidance {
		final String location, reason, fix;

		Guidance(String location, String reason, String fix) {
			this.location = Clean(location);
			this.reason = Clean(reason);
			this.fix = Clean(fix);
		}

		private static String Clean(String text) {
			return Safe.Redact(text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' '));
		}

		public String toString() {
			return location + "\n    원인  " + reason + "\n    조치  " + fix;
		}
	}

	String Issue(boolean required, String location, String reason, String fix) {
		return Issue(required, new Guidance(location, reason, fix));
	}

	String Issue(boolean required, Guidance item) {
		String text = item.toString();
		if (guidance.putIfAbsent(text, item) == null) {
			(required ? review : warnings).add(text);
		} else if (required && warnings.remove(text)) {
			review.add(text);
		}
		return text;
	}

	Set<String> Required() {
		Set<String> issues = new LinkedHashSet<>(review);
		issues.addAll(charset.errors);
		return issues;
	}

	boolean Analyzed() {
		return review.isEmpty() && charset.errors.isEmpty();
	}

	boolean Ready() {
		return !forced && (skipped && clean == null && warnings.isEmpty() || verified) && !verifiedFingerprint.isEmpty() && Analyzed()
				&& (charset.changes.isEmpty() || encodingApproved) && Approved();
	}

	// 강제 전환도 사본 준비, 사용자 승인과 원본 검사를 통과한 경우에만 허용
	boolean Forceable() {
		return !cleanRequested && clean == null && appliedPath == null && !verified && !verifiedFingerprint.isEmpty() && Analyzed()
				&& !script.isEmpty() && !settings.isEmpty() && Approved() && (charset.changes.isEmpty() || encodingApproved)
				&& (skipped ? !warnings.isEmpty() : result != null || ant.equals("실패") || gradle.equals("실패"));
	}

	boolean Approved() {
		return (!eclipse.NeedsApproval() || eclipseApproved) && (factory.jars.isEmpty() || factoryApproved);
	}

	String Analysis() {
		return !Analyzed() ? "수정 필요 " + Required().size() + "건" : warnings.isEmpty() ? "분석 완료" : "확인 권장 " + warnings.size() + "건";
	}

	String Status() {
		if (skipped) {
			return "검증 안 함";
		}
		Comparison.Result comparison = result;
		return comparison != null ? comparison.Status() : reason.isEmpty() ? "대기" : "검증 불가";
	}

	String ApplyDetail() {
		return applied + (clean == null ? "" : "  / " + clean.Summary()) + (appliedPath == null ? "" : "  " + appliedPath)
				+ (backupPath == null ? "" : "  / Ant 백업  " + backupPath);
	}

	// 빌드와 원본 확인까지 끝난 비교 결과에만 현재 검증 기준을 적용
	boolean Evaluate(boolean strict) {
		if (forced || result == null || verifiedFingerprint.isEmpty() || !Analyzed() || skipped) {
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
		cleanRequested = false;
		clean = null;
		result = null;
		reason = antLog = gradleLog = antFailure = gradleFailure = verifiedFingerprint = "";
		ant = gradle = "대기";
		if (!"적용 완료".equals(applied)) {
			applied = "대기";
		}
	}

	String Warning() {
		return warnings.isEmpty() ? "" : "전환 전 확인  " + warnings.size() + "건\n• " + Safe.Redact(String.join("\n• ", warnings));
	}

	String Review() {
		Set<String> issues = Required();
		if (issues.isEmpty()) {
			return "";
		}
		StringBuilder text = new StringBuilder("수동 검토 필요  " + issues.size() + "건");
		int number = 0;
		for (String issue : issues) {
			text.append("\n").append(++number).append(". ").append(Safe.Redact(issue));
		}
		return text.toString();
	}

	String Summary() {
		StringJoiner eclipseInfo = new StringJoiner("\n", "\n", "").setEmptyValue("");
		for (String info : Arrays.asList(eclipse.Summary(), ide.Summary(), junit.Summary(), dependencies.Summary(), factory.Summary(), launch.Summary())) {
			if (!info.isEmpty()) {
				eclipseInfo.add(info);
			}
		}
		return (Analyzed() ? "" : Review() + "\n\n") + (warnings.isEmpty() ? "" : Warning() + "\n\n")
				+ root + "\nTarget  " + target + "\nJAR  " + jar + "\n컴파일 출력  " + classes
				+ "\n소스  " + sources + "\nsource / target / release  " + source + " / " + level + " / " + release
				+ "\ndebug / debuglevel / fork  " + debug + " / " + debugLevel + " / " + fork
				+ "\ndeprecation / nowarn  " + deprecation + " / " + nowarn
				+ "\nAnt 인코딩  " + (encoding.isEmpty() ? "미지정" : encoding) + "\n컴파일 인코딩  " + charset.target
				+ "\n컴파일러 인수  " + args + "\n클래스패스  " + classpath
				+ eclipseInfo
				+ "\n리소스  " + resources + "\nJAR 내용  " + contents + "\nManifest  " + manifest
				+ "\n\n" + String.join("\n", notes);
	}
}
