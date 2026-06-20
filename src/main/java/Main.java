import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jline.reader.*;
import org.jline.reader.impl.*;
import org.jline.terminal.*;

public class Main {

    static String currentDirectory = System.getProperty("user.dir");
    static Map<String, String> completionSpecs = new HashMap<>();
    static List<long[]> backgroundJobs = new ArrayList<>();
    static List<String> backgroundCommands = new ArrayList<>();
    static List<Process> backgroundProcesses = new ArrayList<>();
    static int nextJobNumber = 1;

    public static void main(String[] args) throws Exception {

        Terminal terminal = TerminalBuilder.builder()
                .build();

        DefaultParser parser = new DefaultParser();
        parser.setEscapeChars(null); // don't let JLine eat backslashes

        LineReader reader = LineReaderBuilder.builder()
                .terminal(terminal)
                .completer(new Completer() {
                    @Override
                    public void complete(LineReader reader,
                            ParsedLine line,
                            List<Candidate> candidates) {

                        String word = line.word();

                        for (String builtin : new String[] { "echo", "exit", "type", "pwd", "cd", "complete",
                                "jobs" }) {
                            if (builtin.startsWith(word) && !word.equals(builtin)) {
                                candidates.add(new Candidate(builtin, builtin, null, null, null, null, true));
                            }
                        }

                        String pathEnv = System.getenv("PATH");
                        if (pathEnv != null) {
                            for (String dir : pathEnv.split(File.pathSeparator)) {
                                File folder = new File(dir);
                                if (!folder.exists() || !folder.isDirectory())
                                    continue;
                                File[] files = folder.listFiles();
                                if (files == null)
                                    continue;
                                for (File file : files) {
                                    String name = file.getName();
                                    if (name.startsWith(word) && !word.equals(name)
                                            && file.canExecute() && file.isFile()) {
                                        candidates.add(new Candidate(name, name, null, null, null, null, true));
                                    }
                                }
                            }
                        }
                    }
                })
                .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true)
                .option(LineReader.Option.AUTO_LIST, false)
                .option(LineReader.Option.AUTO_MENU, false)
                .option(LineReader.Option.RECOGNIZE_EXACT, false)
                .variable(LineReader.BELL_STYLE, "terminal")
                .build();

        // Custom TAB widget: bell on first press, list on second
        reader.getWidgets().put("my-complete", () -> {
            String buffer = reader.getBuffer().toString();

            // Determine if we're completing a command or a filename argument
            int lastSpace = buffer.lastIndexOf(' ');
            boolean isArgument = lastSpace >= 0;
            String word = isArgument ? buffer.substring(lastSpace + 1) : buffer.trim();

            if (isArgument) {
                // Check if there's a registered completer for this command
                String[] bufferParts = buffer.trim().split("\\s+");
                String commandName = bufferParts[0];

                if (completionSpecs.containsKey(commandName)) {
                    String script = completionSpecs.get(commandName);

                    // argv[2]: word being completed (may be empty)
                    // argv[2]: word being completed (may be empty)
                    String currentWord = word;
                    // argv[3]: word before current word
                    String prevWord;
                    if (word.isEmpty()) {
                        // cursor after space: previous word is last token in buffer
                        prevWord = bufferParts.length > 1 ? bufferParts[bufferParts.length - 1] : "";
                    } else {
                        // cursor mid-word: previous word is second-to-last token
                        // bufferParts includes the partial word, so index is length-2
                        prevWord = bufferParts.length >= 2 ? bufferParts[bufferParts.length - 2] : "";
                    }

                    try {
                        ProcessBuilder pb = new ProcessBuilder(script, commandName, currentWord, prevWord);
                        pb.redirectErrorStream(false);
                        String compLine = buffer;
                        String compPoint = String.valueOf(compLine.getBytes().length);
                        pb.environment().put("COMP_LINE", compLine);
                        pb.environment().put("COMP_POINT", compPoint);
                        Process process = pb.start();
                        process.waitFor();
                        String output = new String(process.getInputStream().readAllBytes()).trim();

                        List<String> candidates = new ArrayList<>();
                        if (!output.isEmpty()) {
                            for (String line : output.split("\n")) {
                                String c = line.trim();
                                if (!c.isEmpty())
                                    candidates.add(c);
                            }
                        }
                        Collections.sort(candidates);

                        if (candidates.isEmpty()) {
                            terminal.writer().print("\007");
                            terminal.writer().flush();
                        } else if (candidates.size() == 1) {
                            String prefix = word.isEmpty()
                                    ? buffer
                                    : buffer.substring(0, lastSpace + 1);
                            reader.getBuffer().clear();
                            reader.getBuffer().write(prefix + candidates.get(0) + " ");
                            reader.callWidget(LineReader.REDRAW_LINE);
                            reader.callWidget(LineReader.REDISPLAY);
                        } else {
                            // Multiple candidates: compute LCP
                            String lcp = candidates.get(0);
                            for (String c : candidates) {
                                while (!c.startsWith(lcp))
                                    lcp = lcp.substring(0, lcp.length() - 1);
                            }

                            if (lcp.length() > currentWord.length()) {
                                // LCP extends beyond current input: complete to LCP, no trailing char
                                String prefix = word.isEmpty()
                                        ? buffer
                                        : buffer.substring(0, lastSpace + 1);
                                reader.getBuffer().clear();
                                reader.getBuffer().write(prefix + lcp);
                                reader.callWidget(LineReader.REDRAW_LINE);
                                reader.callWidget(LineReader.REDISPLAY);
                            } else {
                                // LCP == current input: bell on first TAB, list on second
                                terminal.writer().print("\007");
                                terminal.writer().flush();
                                try {
                                    int key = terminal.reader().read();
                                    if (key == '\t') {
                                        terminal.writer().println();
                                        terminal.writer().println(String.join("  ", candidates));
                                        terminal.writer().flush();
                                        reader.callWidget(LineReader.REDRAW_LINE);
                                        reader.callWidget(LineReader.REDISPLAY);
                                    }
                                } catch (java.io.IOException e) {
                                    // ignore
                                }
                            }
                        }
                    } catch (Exception e) {
                        terminal.writer().print("\007");
                        terminal.writer().flush();
                    }
                    return true;
                }

                // ... rest of existing filename completion logic unchanged
                // Filename completion
                List<String> matches = new ArrayList<>();

                int lastSlash = word.lastIndexOf('/');
                String pathPrefix;
                String filePrefix;

                if (lastSlash >= 0) {
                    pathPrefix = word.substring(0, lastSlash + 1);
                    filePrefix = word.substring(lastSlash + 1);
                    File dir = new File(currentDirectory, pathPrefix);
                    File[] files = dir.listFiles();
                    if (files != null) {
                        for (File file : files) {
                            if (file.getName().startsWith(filePrefix)) {
                                matches.add(pathPrefix + file.getName());
                            }
                        }
                    }
                } else {
                    pathPrefix = "";
                    filePrefix = word;
                    File cwd = new File(currentDirectory);
                    File[] files = cwd.listFiles();
                    if (files != null) {
                        for (File file : files) {
                            if (file.getName().startsWith(filePrefix)) {
                                matches.add(file.getName());
                            }
                        }
                    }
                }
                Collections.sort(matches);

                if (matches.isEmpty()) {
                    terminal.writer().print("\007");
                    terminal.writer().flush();
                } else if (matches.size() == 1) {
                    String match = matches.get(0);
                    File matchedFile = new File(currentDirectory, match);
                    String suffix = matchedFile.isDirectory() ? "/" : " ";
                    reader.getBuffer().clear();
                    reader.getBuffer().write(buffer.substring(0, lastSpace + 1) + match + suffix);
                    reader.callWidget(LineReader.REDRAW_LINE);
                    reader.callWidget(LineReader.REDISPLAY);
                } else {
                    // Compute LCP across all matches
                    String lcp = matches.get(0);
                    for (String m : matches) {
                        while (!m.startsWith(lcp))
                            lcp = lcp.substring(0, lcp.length() - 1);
                    }

                    if (lcp.length() > word.length()) {
                        // LCP extends beyond current input: complete to LCP (no trailing char)
                        reader.getBuffer().clear();
                        reader.getBuffer().write(buffer.substring(0, lastSpace + 1) + lcp);
                        reader.callWidget(LineReader.REDRAW_LINE);
                        reader.callWidget(LineReader.REDISPLAY);
                    } else {
                        // LCP == current input: bell on first TAB, list on second
                        terminal.writer().print("\007");
                        terminal.writer().flush();
                        try {
                            int key = terminal.reader().read();
                            if (key == '\t') {
                                List<String> display = new ArrayList<>();
                                for (String match : matches) {
                                    File f = new File(currentDirectory, match);
                                    display.add(f.isDirectory() ? match + "/" : match);
                                }
                                terminal.writer().println();
                                terminal.writer().println(String.join("  ", display));
                                terminal.writer().flush();
                                reader.callWidget(LineReader.REDRAW_LINE);
                                reader.callWidget(LineReader.REDISPLAY);
                            }
                        } catch (java.io.IOException e) {
                            // ignore
                        }
                    }
                }
            } else {
                // Command completion (existing logic)
                List<String> matches = new ArrayList<>();
                for (String builtin : new String[] { "echo", "exit", "type", "pwd", "cd" }) {
                    if (builtin.startsWith(word) && !word.equals(builtin))
                        matches.add(builtin);
                }
                String pathEnv = System.getenv("PATH");
                if (pathEnv != null) {
                    Set<String> seen = new HashSet<>(matches);
                    for (String dir : pathEnv.split(File.pathSeparator)) {
                        File folder = new File(dir);
                        if (!folder.exists() || !folder.isDirectory())
                            continue;
                        File[] files = folder.listFiles();
                        if (files == null)
                            continue;
                        for (File file : files) {
                            String name = file.getName();
                            if (name.startsWith(word) && !word.equals(name)
                                    && file.canExecute() && file.isFile() && seen.add(name)) {
                                matches.add(name);
                            }
                        }
                    }
                }
                Collections.sort(matches);

                if (matches.isEmpty()) {
                    terminal.writer().print("\007");
                    terminal.writer().flush();
                } else {
                    String lcp = matches.get(0);
                    for (String m : matches) {
                        while (!m.startsWith(lcp))
                            lcp = lcp.substring(0, lcp.length() - 1);
                    }

                    if (lcp.length() > word.length()) {
                        boolean unique = matches.size() == 1;
                        reader.getBuffer().clear();
                        reader.getBuffer().write(lcp + (unique ? " " : ""));
                        reader.callWidget(LineReader.REDRAW_LINE);
                        reader.callWidget(LineReader.REDISPLAY);
                    } else {
                        terminal.writer().print("\007");
                        terminal.writer().flush();
                        try {
                            int key = terminal.reader().read();
                            if (key == '\t') {
                                terminal.writer().println();
                                terminal.writer().println(String.join("  ", matches));
                                terminal.writer().flush();
                                reader.callWidget(LineReader.REDRAW_LINE);
                                reader.callWidget(LineReader.REDISPLAY);
                            }
                        } catch (java.io.IOException e) {
                            // ignore
                        }
                    }
                }
            }
            return true;
        });

        reader.getKeyMaps().get(LineReader.MAIN).bind(new org.jline.reader.Reference("my-complete"), "\t");

        while (true)

        {
            reapJobs(terminal);
            String input = reader.readLine("$ ");

            if (input == null) {
                break;
            }

            List<String> parts = parseCommand(input);

            // Strip background &
            boolean background = false;
            if (!parts.isEmpty() && parts.get(parts.size() - 1).equals("&")) {
                background = true;
                parts = new ArrayList<>(parts.subList(0, parts.size() - 1));
            }

            // Check for pipeline
            if (parts.contains("|")) {
                List<List<String>> stages = new ArrayList<>();
                List<String> stageParts = new ArrayList<>();
                for (String part : parts) {
                    if (part.equals("|")) {
                        stages.add(stageParts);
                        stageParts = new ArrayList<>();
                    } else
                        stageParts.add(part);
                }
                stages.add(stageParts);

                Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd", "complete", "jobs");

                // Build list of ProcessBuilders (null = builtin stage)
                List<ProcessBuilder> builders = new ArrayList<>();
                List<Integer> builtinIndices = new ArrayList<>();

                for (int s = 0; s < stages.size(); s++) {
                    List<String> stage = stages.get(s);
                    String stageCmd = stage.get(0);

                    if (builtins.contains(stageCmd)) {
                        // Placeholder — we'll handle builtins separately
                        builtinIndices.add(s);
                        builders.add(null);
                    } else {
                        String execPath = findExecutable(stageCmd);
                        if (execPath == null) {
                            System.out.println(stageCmd + ": command not found");
                            builders = null;
                            break;
                        }
                        List<String> cmdArgs = new ArrayList<>();
                        cmdArgs.add(execPath);
                        for (int i = 1; i < stage.size(); i++)
                            cmdArgs.add(stage.get(i));
                        ProcessBuilder pb = new ProcessBuilder(cmdArgs);
                        pb.directory(new File(currentDirectory));
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        builders.add(pb);
                    }
                }

                if (builders == null) {
                    continue;
                }

                // For all-external pipelines with no builtins, use startPipeline
                if (builtinIndices.isEmpty()) {
                    List<ProcessBuilder> realBuilders = new ArrayList<>(builders);
                    realBuilders.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);
                    realBuilders.get(realBuilders.size() - 1).redirectOutput(ProcessBuilder.Redirect.INHERIT);
                    List<Process> pipeline = ProcessBuilder.startPipeline(realBuilders);
                    pipeline.get(pipeline.size() - 1).waitFor();
                    for (int i = 0; i < pipeline.size() - 1; i++)
                        pipeline.get(i).destroy();
                    continue;
                }

                // Mixed pipeline: run stage by stage, threading data through byte arrays
                byte[] stdinData = null; // input to current stage

                for (int s = 0; s < stages.size(); s++) {
                    List<String> stage = stages.get(s);
                    String stageCmd = stage.get(0);
                    boolean isLast = (s == stages.size() - 1);
                    boolean isBuiltin = builtins.contains(stageCmd);

                    if (isBuiltin) {
                        // Capture builtin output to byte array (unless last stage)
                        java.io.ByteArrayOutputStream baos = isLast ? null : new java.io.ByteArrayOutputStream();
                        PrintStream outStream = isLast ? System.out : new PrintStream(baos);
                        PrintStream oldOut = System.out;
                        System.setOut(outStream);

                        // Execute builtin
                        if (stageCmd.equals("echo")) {
                            StringBuilder sb = new StringBuilder();
                            for (int i = 1; i < stage.size(); i++) {
                                sb.append(stage.get(i));
                                if (i < stage.size() - 1)
                                    sb.append(" ");
                            }
                            System.out.println(sb);
                        } else if (stageCmd.equals("pwd")) {
                            System.out.println(currentDirectory);
                        } else if (stageCmd.equals("type")) {
                            String typeCmd = stage.get(1);
                            if (Set.of("echo", "exit", "type", "pwd", "cd", "complete", "jobs").contains(typeCmd)) {
                                System.out.println(typeCmd + " is a shell builtin");
                            } else {
                                String p = findExecutable(typeCmd);
                                System.out.println(p != null ? typeCmd + " is " + p : typeCmd + ": not found");
                            }
                        }
                        // Add other builtins as needed

                        System.setOut(oldOut);
                        stdinData = isLast ? null : baos.toByteArray();

                    } else {
                        ProcessBuilder pb = builders.get(s);
                        if (stdinData != null) {
                            pb.redirectInput(ProcessBuilder.Redirect.PIPE);
                        } else {
                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        }
                        if (isLast) {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        } else {
                            pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                        }

                        Process proc = pb.start();

                        if (stdinData != null) {
                            final byte[] data = stdinData;
                            Thread writer = new Thread(() -> {
                                try {
                                    proc.getOutputStream().write(data);
                                    proc.getOutputStream().close();
                                } catch (IOException e) {
                                    /* ignore */ }
                            });
                            writer.setDaemon(true);
                            writer.start();
                        }

                        if (!isLast) {
                            stdinData = proc.getInputStream().readAllBytes();
                        }
                        proc.waitFor();
                    }
                }
                continue;
            }

            // Normal (non-pipeline) handling continues below...
            Redirection redirection = handleRedirection(parts);
            parts = redirection.commandParts;

            String command = parts.get(0);

            if (command.equals("exit")) {
                return;
            }

            else if (command.equals("echo")) {

                StringBuilder output = new StringBuilder();

                for (int i = 1; i < parts.size(); i++) {

                    output.append(parts.get(i));

                    if (i != parts.size() - 1) {

                        output.append(" ");
                    }
                }

                if (redirection.outputFile != null) {

                    PrintStream file;

                    if (redirection.append) {

                        file = new PrintStream(
                                new FileOutputStream(
                                        redirection.outputFile,
                                        true));

                    } else {

                        file = new PrintStream(
                                new File(
                                        redirection.outputFile));
                    }

                    file.println(output.toString());

                    file.close();

                } else {

                    System.out.println(output.toString());

                }

                if (redirection.errorFile != null) {

                    PrintStream error;

                    if (redirection.errorAppend) {

                        error = new PrintStream(
                                new FileOutputStream(
                                        redirection.errorFile,
                                        true));

                    } else {

                        error = new PrintStream(
                                new File(
                                        redirection.errorFile));

                    }

                    error.close();

                }
            }

            else if (command.equals("pwd")) {

                System.out.println(currentDirectory);
            }

            else if (command.equals("cd")) {

                String directory = parts.get(1);

                File target;

                // Handle ~
                if (directory.equals("~")) {

                    target = new File(System.getenv("HOME"));

                }

                // Absolute path
                else if (directory.startsWith("/")) {

                    target = new File(directory);

                }

                // Relative path
                else {

                    target = new File(currentDirectory, directory);
                }

                if (target.exists() && target.isDirectory()) {

                    currentDirectory = target.getCanonicalPath();

                } else {

                    System.out.println(
                            "cd: " + directory + ": No such file or directory");
                }
            }

            else if (command.equals("type")) {

                String typeCommand = parts.get(1);

                if (typeCommand.equals("echo") ||
                        typeCommand.equals("exit") ||
                        typeCommand.equals("type") ||
                        typeCommand.equals("pwd") ||
                        typeCommand.equals("cd") ||
                        typeCommand.equals("complete") ||
                        typeCommand.equals("jobs")) {
                    System.out.println(typeCommand + " is a shell builtin");
                } else {

                    String path = findExecutable(typeCommand);

                    if (path != null) {
                        System.out.println(typeCommand + " is " + path);
                    } else {
                        System.out.println(typeCommand + ": not found");
                    }
                }
            } else if (command.equals("complete")) {
                if (parts.size() >= 4 && parts.get(1).equals("-C")) {
                    String script = parts.get(2);
                    String cmd = parts.get(3);
                    completionSpecs.put(cmd, script);
                } else if (parts.size() >= 3 && parts.get(1).equals("-p")) {
                    String cmd = parts.get(2);
                    if (completionSpecs.containsKey(cmd)) {
                        System.out.println("complete -C '" + completionSpecs.get(cmd) + "' " + cmd);
                    } else {
                        System.out.println("complete: " + cmd + ": no completion specification");
                    }
                } else if (parts.size() >= 3 && parts.get(1).equals("-r")) {
                    String cmd = parts.get(2);
                    completionSpecs.remove(cmd); // no-op if not present, no error
                }
            } else if (command.equals("jobs")) {
                List<Integer> toRemove = new ArrayList<>();
                int size = backgroundJobs.size();

                for (int i = 0; i < size; i++) {
                    long jobNumber = backgroundJobs.get(i)[0];
                    Process proc = backgroundProcesses.get(i);
                    String cmd = backgroundCommands.get(i);

                    char marker;
                    if (i == size - 1)
                        marker = '+';
                    else if (i == size - 2)
                        marker = '-';
                    else
                        marker = ' ';

                    boolean alive = proc.isAlive();
                    String status;
                    String displayCmd;
                    if (alive) {
                        status = "Running";
                        displayCmd = cmd;
                    } else {
                        status = "Done";
                        displayCmd = cmd.endsWith(" &") ? cmd.substring(0, cmd.length() - 2) : cmd;
                        toRemove.add(i);
                    }

                    String statusField = String.format("%-24s", status);
                    System.out.println("[" + jobNumber + "]" + marker + "  " + statusField + displayCmd);
                }

                // Remove done jobs in reverse order
                for (int i = toRemove.size() - 1; i >= 0; i--) {
                    int idx = toRemove.get(i);
                    backgroundJobs.remove(idx);
                    backgroundCommands.remove(idx);
                    backgroundProcesses.remove(idx);
                }
            }

            else {
                String executablePath = findExecutable(command);

                if (executablePath != null) {

                    // Check if last token is &

                    // Use sh -c with exec -a to set argv[0]
                    List<String> shCommand = new ArrayList<>();
                    shCommand.add("sh");
                    shCommand.add("-c");
                    // exec -a sets argv[0] to bare command name
                    StringBuilder cmd = new StringBuilder("exec -a '");
                    cmd.append(command.replace("'", "'\\''")).append("' ");
                    cmd.append("'").append(executablePath.replace("'", "'\\''")).append("'");
                    for (int i = 1; i < parts.size(); i++) {
                        cmd.append(" '").append(parts.get(i).replace("'", "'\\''")).append("'");
                    }
                    shCommand.add(cmd.toString());
                    ProcessBuilder pb = new ProcessBuilder(shCommand);

                    if (redirection.outputFile != null) {
                        if (redirection.append) {
                            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(redirection.outputFile)));
                        } else {
                            pb.redirectOutput(new File(redirection.outputFile));
                        }
                    } else {
                        pb.inheritIO();
                    }

                    if (redirection.errorFile != null) {
                        if (redirection.errorAppend) {
                            pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(redirection.errorFile)));
                        } else {
                            pb.redirectError(new File(redirection.errorFile));
                        }
                    } else {
                        pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                    }

                    Process process = pb.start();

                    if (background) {
                        // Calculate next job number: 1 if table empty, else max+1
                        int jobNumber;
                        if (backgroundJobs.isEmpty()) {
                            jobNumber = 1;
                        } else {
                            int max = 0;
                            for (long[] job : backgroundJobs) {
                                if (job[0] > max)
                                    max = (int) job[0];
                            }
                            jobNumber = max + 1;
                        }

                        long pid = process.pid();
                        backgroundJobs.add(new long[] { jobNumber, pid });
                        String cmdString = String.join(" ", parts) + " &";
                        backgroundCommands.add(cmdString);
                        backgroundProcesses.add(process);
                        System.out.println("[" + jobNumber + "] " + pid);
                    } else {
                        process.waitFor();
                    }

                } else {
                    System.out.println(command + ": command not found");
                }
            }
        }
    }

    private static String findExecutable(String command) {

        String path = System.getenv("PATH");

        if (path != null) {

            String[] directories = path.split(File.pathSeparator);

            for (String directory : directories) {

                File file = new File(directory, command);

                if (file.exists() && file.canExecute()) {

                    return file.getPath();
                }
            }
        }

        return null;
    }

    private static List<String> parseCommand(String input) {

        List<String> args = new ArrayList<>();

        StringBuilder current = new StringBuilder();

        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;

        for (int i = 0; i < input.length(); i++) {

            char ch = input.charAt(i);

            // Backslash handling
            // Backslash handling
            if (ch == '\\') {
                if (inSingleQuote) {
                    current.append(ch);
                    continue; // ← add this
                }
                if (inDoubleQuote) {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '"' || next == '\\') {
                            current.append(next);
                            i++;
                        } else {
                            current.append('\\');
                        }
                    }
                    continue; // ← add this
                }
                // Outside quotes
                i++;
                if (i < input.length()) {
                    current.append(input.charAt(i));
                }
                continue;
            }
            // Single quote toggle
            if (ch == '\'' && !inDoubleQuote) {

                inSingleQuote = !inSingleQuote;

                continue;
            }

            // Double quote toggle
            if (ch == '"' && !inSingleQuote) {

                inDoubleQuote = !inDoubleQuote;

                continue;
            }

            // Space delimiter outside quotes
            if ((ch == ' ' || ch == '\t')
                    && !inSingleQuote
                    && !inDoubleQuote) {

                if (current.length() > 0) {

                    args.add(current.toString());

                    current.setLength(0);
                }

            }

            else {

                current.append(ch);
            }
        }

        if (current.length() > 0) {

            args.add(current.toString());
        }

        return args;
    }

    private static class Redirection {

        List<String> commandParts;

        String outputFile;

        String errorFile;

        boolean append;

        boolean errorAppend;

        Redirection(List<String> commandParts,
                String outputFile,
                String errorFile,
                boolean append,
                boolean errorAppend) {

            this.commandParts = commandParts;

            this.outputFile = outputFile;

            this.errorFile = errorFile;

            this.append = append;

            this.errorAppend = errorAppend;
        }
    }

    private static Redirection handleRedirection(List<String> parts) {

        List<String> commandParts = new ArrayList<>();

        String outputFile = null;

        String errorFile = null;

        boolean append = false;

        boolean errorAppend = false;

        for (int i = 0; i < parts.size(); i++) {

            String part = parts.get(i);

            if (part.equals(">>") || part.equals("1>>")) {

                outputFile = parts.get(i + 1);

                append = true;

                break;

            } else if (part.equals(">") || part.equals("1>")) {

                outputFile = parts.get(i + 1);

                append = false;

                break;

            } else if (part.equals("2>>")) {

                errorFile = parts.get(i + 1);

                errorAppend = true;

                break;

            } else if (part.equals("2>")) {

                errorFile = parts.get(i + 1);

                errorAppend = false;

                break;

            } else {

                commandParts.add(part);

            }
        }

        return new Redirection(
                commandParts,
                outputFile,
                errorFile,
                append,
                errorAppend);
    }

    private static void reapJobs(Terminal terminal) {
        List<Integer> toRemove = new ArrayList<>();
        int size = backgroundJobs.size();

        for (int i = 0; i < size; i++) {
            Process proc = backgroundProcesses.get(i);
            if (!proc.isAlive()) {
                long jobNumber = backgroundJobs.get(i)[0];
                String cmd = backgroundCommands.get(i);
                String displayCmd = cmd.endsWith(" &") ? cmd.substring(0, cmd.length() - 2) : cmd;
                String statusField = String.format("%-24s", "Done");

                char marker;
                if (i == size - 1)
                    marker = '+';
                else if (i == size - 2)
                    marker = '-';
                else
                    marker = ' ';

                terminal.writer().println("[" + jobNumber + "]" + marker + "  " + statusField + displayCmd);
                terminal.writer().flush();
                toRemove.add(i);
            }
        }

        for (int i = toRemove.size() - 1; i >= 0; i--) {
            int idx = toRemove.get(i);
            backgroundJobs.remove(idx);
            backgroundCommands.remove(idx);
            backgroundProcesses.remove(idx);
        }
    }
}