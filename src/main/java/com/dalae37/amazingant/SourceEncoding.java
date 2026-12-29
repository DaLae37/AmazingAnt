package com.dalae37.amazingant;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.*;

final class SourceEncoding {
	static final List<String> CHOICES = Arrays.asList("UTF-8", "MS949", "EUC-KR");
	final String selected, target;
	static final int LIMIT = 16 * Safe.MB;
	final Map<String, Change> changes = new TreeMap<>();
	final List<String> errors = new ArrayList<>(), details = new ArrayList<>();
	private final List<String> ambiguous = new ArrayList<>();
	private final Map<String, Integer> counts = new TreeMap<>();
	private int total;

	SourceEncoding(String declared, String selected) {
		this.selected = selected;
		target = !selected.isEmpty() ? selected : declared.isEmpty() ? "UTF-8" : declared;
	}

	// 프로젝트명이 같아도 실제 폴더별로 설정을 저장하고 변환 동의는 저장하지 않음
	static String Key(Path root) {
		return "encoding." + Safe.Hex(Safe.Digest().digest(root.toString().getBytes(StandardCharsets.UTF_8)));
	}

	static SourceEncoding Scan(Project p, String selected) throws IOException {
		SourceEncoding result = new SourceEncoding(p.encoding, selected);
		Charset target;
		try {
			target = Charset.forName(result.target);
		} catch (IllegalArgumentException e) {
			result.errors.add("지원하지 않는 컴파일 인코딩  " + result.target);
			return result;
		}
		Set<Path> seen = new HashSet<>();
		for (Project.Files source : p.sources) {
			Path dir = Safe.Local(p.root, source.dir);
			try (Stream<Path> stream = Safe.Paths(dir, null).stream()) {
				Iterator<Path> it = stream.iterator();
				while (it.hasNext()) {
					Safe.Check();
					Path file = it.next();
					if (!file.toString().endsWith(".java") || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
						continue;
					}
					String name = dir.relativize(file).toString().replace(File.separatorChar, '/');
					if (!source.includes.isEmpty() && !AntAnalyzer.Match(source.includes, name)
							|| AntAnalyzer.Match(source.excludes, name) || !seen.add(file)) {
						continue;
					}
					// 형상관리 정보와 Gradle 캐시는 백업 및 변환 대상에서 제외
					if (Protected(p.root.relativize(file))) {
						continue;
					}
					String path = p.root.relativize(file).toString().replace(File.separatorChar, '/');
					if (!Safe.Local(p.root, path).equals(file)) {
						throw new IOException("소스 경로 확인 필요  " + path);
					}
					result.total++;
					try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
						result.Inspect(path, Safe.Read(in, LIMIT), target, p.junit);
					} catch (IOException e) {
						result.errors.add(path + "  " + Safe.Error(e));
					}
				}
			}
		}
		Collections.sort(result.details);
		Collections.sort(result.ambiguous);
		return result;
	}

	private static boolean Protected(Path path) {
		for (Path part : path) {
			if (Safe.Skip(part)) {
				return true;
			}
		}
		return false;
	}

	private static String Hash(byte[] data) {
		return Safe.Hex(Safe.Digest().digest(data));
	}

	// 대체 문자를 허용하지 않고 줄바꿈과 공백을 포함한 전체 문자열을 다시 확인
	private static byte[] Encode(String text, Charset charset) throws CharacterCodingException {
		ByteBuffer bytes = charset.newEncoder().encode(CharBuffer.wrap(text));
		if (!charset.newDecoder().decode(bytes.duplicate()).toString().equals(text)) {
			throw new CharacterCodingException();
		}
		byte[] result = new byte[bytes.remaining()];
		bytes.get(result);
		return result;
	}

	static final class Change {
		final String from, before, after, description;

		Change(String from, byte[] before, byte[] after, String description) {
			this.from = from;
			this.before = Hash(before);
			this.after = Hash(after);
			this.description = description;
		}
	}

	// 분석 시 확인한 파일과 변환 결과를 검증용 사본과 실제 적용에 동일하게 사용
	byte[] Converted(Path file, Change change) throws IOException {
		Safe.Check();
		byte[] data;
		try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
			data = Safe.Read(in, LIMIT);
		}
		if (!change.before.equals(Hash(data))) {
			throw new IOException("분석 후 소스 변경  " + file);
		}
		String text = Charset.forName(change.from).newDecoder().decode(ByteBuffer.wrap(data)).toString();
		byte[] encoded = Encode(text.startsWith("\ufeff") ? text.substring(1) : text, Charset.forName(target));
		if (!change.after.equals(Hash(encoded))) {
			throw new IOException("인코딩 변환 결과 변경  " + file);
		}
		return encoded;
	}

	void ConvertCopy(Project p, Path root) throws IOException {
		if (changes.isEmpty()) {
			return;
		}
		if (!p.encodingApproved || !root.equals(root.toRealPath()) || root.startsWith(p.root) || p.root.startsWith(root)) {
			throw new IOException("승인한 임시 사본에서만 변환 가능");
		}
		for (Map.Entry<String, Change> entry : changes.entrySet()) {
			Path copy = Safe.Local(root, entry.getKey());
			Files.write(copy, Converted(copy, entry.getValue()), StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
		}
	}

	static String Decode(byte[] data, Charset encoding) {
		try {
			return encoding.newDecoder().decode(ByteBuffer.wrap(data)).toString();
		} catch (CharacterCodingException e) {
			return null;
		}
	}

	private void Inspect(String path, byte[] data, Charset encoding, EclipseJUnit junit) {
		boolean ascii = true;
		for (byte b : data) {
			if (b < 0) {
				ascii = false;
			}
		}
		boolean bom = data.length >= 3 && data[0] == (byte)0xef && data[1] == (byte)0xbb && data[2] == (byte)0xbf;
		String utf = Decode(data, StandardCharsets.UTF_8);
		String text = encoding.equals(StandardCharsets.UTF_8) ? utf : Decode(data, encoding);
		String from = target;
		if (!ascii && !bom && utf != null && text != null) {
			String other = encoding.equals(StandardCharsets.UTF_8) ? Decode(data, Charset.forName("MS949")) : utf;
			if (other != null && !text.equals(other)) {
				ambiguous.add(path);
			}
		}
		// 양쪽에서 모두 읽히는 바이트는 컴파일 설정을 우선하고, 추정만으로 원본을 변경하지 않음
		if (bom || text == null) {
			from = utf != null || bom ? "UTF-8" : "MS949";
			text = utf != null || bom ? utf : Decode(data, Charset.forName(from));
		}
		if (text == null || text.indexOf('\0') >= 0) {
			errors.add(path + "  인코딩 판별 불가");
			return;
		}
		if (bom) {
			text = text.substring(1);
		}
		if (junit.present) {
			junit.Inspect(path, text);
		}
		String label = ascii ? "ASCII" : bom ? "UTF-8 BOM" : from;
		if (from.equals("MS949") && !ascii && text.equals(Decode(data, Charset.forName("EUC-KR")))) {
			label = "MS949 / EUC-KR 호환";
		}
		counts.merge(label, 1, Integer::sum);
		if (bom || !from.equals(target)) {
			try {
				String description = label + " → " + target + (bom ? " (BOM 제거)" : "");
				changes.put(path, new Change(from, data, Encode(text, encoding), description));
				details.add(path + "  " + description);
			} catch (CharacterCodingException e) {
				errors.add(path + "  " + label + " → " + target + " 변환 시 문자 손실. UTF-8을 선택하세요.");
			}
		}
	}

	String Status() {
		return "Java 소스 " + total + "개  ·  " + target + "  ·  변환 " + changes.size() + "개  ·  검토 " + errors.size() + "개";
	}

	String Summary() {
		StringJoiner summary = new StringJoiner("   ");
		counts.forEach((key, count) -> summary.add(key + " " + count + "개"));
		return Status() + "\n인코딩 추정  " + summary
				+ (errors.isEmpty() ? "" : "\n\n검토 필요\n" + String.join("\n", errors))
				+ (details.isEmpty() ? "" : "\n\n변환 대상\n" + String.join("\n", details))
				+ (ambiguous.isEmpty() ? "" : "\n\n여러 인코딩으로 읽을 수 있어 " + target + " 설정을 우선한 파일\n"
						+ String.join("\n", ambiguous));
	}

	// Ant 사본에서도 원래 소스는 JAR에 그대로 넣고 javac에만 별도 컴파일 사본을 전달
	void PrepareAnt(Project p, Path work) throws IOException {
		if (!work.equals(work.toRealPath()) || work.startsWith(p.root) || p.root.startsWith(work)) {
			throw new IOException("원본 프로젝트에서는 컴파일 설정 변경 불가");
		}
		if (changes.isEmpty() && target.equals(p.encoding) && !p.eclipse.NeedsApproval() && !p.dependencies.changed && p.factory.jars.isEmpty() && !p.factory.suppress) {
			return;
		}
		Path xml = Safe.Local(work, p.compileFile);
		Element root = Safe.Xml(Safe.Read(xml));
		Element task = (Element)root.getElementsByTagName("javac").item(p.compileIndex);
		if (task == null) {
			throw new IOException("임시 사본의 javac 설정 확인 필요");
		}
		task.setAttribute("encoding", target);
		p.eclipse.Configure(p, task);
		p.factory.Configure(p, task, work);
		if (!changes.isEmpty()) {
			if (!p.encodingApproved) {
				throw new IOException("변환 확인 필요");
			}
			Path stage = Files.createDirectory(work.resolveSibling("compile-src"));
			List<String> dirs = new ArrayList<>();
			for (Project.Files source : p.sources) {
				Path copy = Safe.Local(stage, source.dir);
				Safe.Snapshot(Safe.Local(work, source.dir), copy);
				dirs.add(copy.toString());
			}
			ConvertCopy(p, stage);
			for (Element child : Safe.Children(task)) {
				if (child.getTagName().equals("src")) {
					task.removeChild(child);
				}
			}
			task.setAttribute("srcdir", String.join(File.pathSeparator, dirs));
		}
		try {
			TransformerFactory factory = TransformerFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
			factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
			try (OutputStream out = Files.newOutputStream(xml, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
				factory.newTransformer().transform(new DOMSource(root), new StreamResult(out));
			}
		} catch (TransformerException e) {
			throw new IOException("임시 Ant 컴파일 설정 저장 실패", e);
		}
	}
}
