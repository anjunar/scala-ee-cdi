import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/**
 * A minimal BSP client for experiment E-C37 (architecture document 18.7 M3): starts the server a build's
 * .bsp/sbt.json names, initializes, lists the build targets and asks for compile, test and run of the target whose
 * id ends with the given suffix, then shuts down. Every message in either direction goes to the log, one per line.
 *
 * Usage: java BspProbe.java <build dir> <log file> <target suffix, e.g. "#hello/Compile"> [<source> <replacement>]
 * With a source and its replacement, the source is replaced after the first round and compile and run are asked again.
 */
public class BspProbe {
  static OutputStream out;
  static InputStream in;
  static PrintStream log;
  static int nextId = 1;
  static final BlockingQueue<String> responses = new LinkedBlockingQueue<>();

  public static void main(String[] args) throws Exception {
    Path dir = Path.of(args[0]).toAbsolutePath();
    log = new PrintStream(new FileOutputStream(args[1]), true, StandardCharsets.UTF_8);
    String suffix = args[2];
    String connection = Files.readString(dir.resolve(".bsp").resolve("sbt.json"));
    Matcher m = Pattern.compile("\"argv\"\\s*:\\s*\\[(.*?)\\]", Pattern.DOTALL).matcher(connection);
    if (!m.find()) throw new IllegalStateException("no argv in .bsp/sbt.json");
    List<String> argv = new ArrayList<>();
    Matcher s = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(m.group(1));
    while (s.find()) argv.add(s.group(1).replace("\\\\", "\\").replace("\\\"", "\""));
    if (System.getProperty("os.name").startsWith("Windows") && Files.exists(Path.of(argv.get(0) + ".bat"))) argv.set(0, argv.get(0) + ".bat");
    log.println("### argv " + argv);
    Process p = new ProcessBuilder(argv).directory(dir.toFile()).redirectError(new File(args[1] + ".stderr")).start();
    out = p.getOutputStream();
    in = p.getInputStream();
    Thread reader = new Thread(BspProbe::readLoop, "bsp-reader");
    reader.setDaemon(true);
    reader.start();

    long t0 = System.currentTimeMillis();
    request("build/initialize", "{\"displayName\":\"bsp-probe\",\"version\":\"0.1\",\"bspVersion\":\"2.1.0\",\"rootUri\":\""
        + dir.toUri() + "\",\"capabilities\":{\"languageIds\":[\"scala\"]}}");
    notifyServer("build/initialized", "{}");
    String targets = request("workspace/buildTargets", "{}");
    Matcher t = Pattern.compile("\"uri\"\\s*:\\s*\"([^\"]*" + Pattern.quote(suffix) + ")\"").matcher(targets);
    if (!t.find()) throw new IllegalStateException("no target ending with " + suffix);
    String compileId = t.group(1);
    String testId = compileId.replace("/Compile", "/Test");
    log.println("### targets " + compileId + " " + testId);
    for (String[] call : new String[][] {
        {"buildTarget/compile", "{\"targets\":[{\"uri\":\"" + compileId + "\"}],\"originId\":\"compile-1\"}"},
        {"buildTarget/test", "{\"targets\":[{\"uri\":\"" + testId + "\"}],\"originId\":\"test-1\"}"},
        {"buildTarget/run", "{\"target\":{\"uri\":\"" + compileId + "\"},\"originId\":\"run-1\"}"},
        {"buildTarget/jvmRunEnvironment", "{\"targets\":[{\"uri\":\"" + compileId + "\"}]}"}}) {
      long c0 = System.currentTimeMillis();
      String r = request(call[0], call[1]);
      log.println("### " + call[0] + " answered in " + (System.currentTimeMillis() - c0) + " ms: " + r);
    }
    if (args.length >= 5) {
      Files.copy(Path.of(args[4]), Path.of(args[3]), StandardCopyOption.REPLACE_EXISTING);
      log.println("### replaced " + args[3] + " with " + args[4]);
      for (String[] call : new String[][] {
          {"buildTarget/compile", "{\"targets\":[{\"uri\":\"" + compileId + "\"}],\"originId\":\"compile-2\"}"},
          {"buildTarget/run", "{\"target\":{\"uri\":\"" + compileId + "\"},\"originId\":\"run-2\"}"}}) {
        long c0 = System.currentTimeMillis();
        String r = request(call[0], call[1]);
        log.println("### " + call[0] + " answered in " + (System.currentTimeMillis() - c0) + " ms: " + r);
      }
    }
    request("build/shutdown", "null");
    notifyServer("build/exit", "null");
    log.println("### done in " + (System.currentTimeMillis() - t0) + " ms");
    p.waitFor(30, TimeUnit.SECONDS);
    p.destroy();
    System.exit(0);
  }

  static synchronized void send(String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    out.write(("Content-Length: " + bytes.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
    out.write(bytes);
    out.flush();
    log.println(">>> " + body);
  }

  static void notifyServer(String method, String params) throws IOException {
    send("{\"jsonrpc\":\"2.0\",\"method\":\"" + method + "\",\"params\":" + params + "}");
  }

  static String request(String method, String params) throws Exception {
    int id = nextId++;
    send("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}");
    Pattern idPattern = Pattern.compile("\"id\"\\s*:\\s*\"?" + id + "\"?[,}]");
    while (true) {
      String r = responses.poll(15, TimeUnit.MINUTES);
      if (r == null) throw new IllegalStateException("no answer to " + method);
      if (idPattern.matcher(r).find()) return r;
    }
  }

  static void readLoop() {
    try {
      while (true) {
        int length = -1;
        String line;
        while (!(line = readLine()).isEmpty()) {
          if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) length = Integer.parseInt(line.substring(15).trim());
        }
        byte[] body = in.readNBytes(length);
        String text = new String(body, StandardCharsets.UTF_8);
        log.println("<<< " + text);
        boolean hasMethod = text.contains("\"method\"");
        boolean hasId = text.matches("(?s).*\"id\"\\s*:.*");
        if (hasId && !hasMethod) responses.add(text);
      }
    } catch (Exception e) {
      log.println("### reader ended: " + e);
    }
  }

  static String readLine() throws IOException {
    StringBuilder b = new StringBuilder();
    int c;
    while ((c = in.read()) != -1) {
      if (c == '\n') break;
      if (c != '\r') b.append((char) c);
    }
    if (c == -1 && b.length() == 0) throw new EOFException();
    return b.toString();
  }
}
