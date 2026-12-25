package com.mystipixel.royalcommon.config;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;

/**
 * Copies keys from a shipped YAML text into an admin's, line by line, without touching a line the admin wrote.
 * Saving through Bukkit would drop comments beside list entries and rewrite inline lists.
 *
 * <p>The parser is only used to find out where things are. After each insertion the result is parsed again and
 * must hold exactly the admin's values plus the new ones; otherwise that insertion is taken back.
 */
final class YamlInsert {

    private static final Pattern LINE_END = Pattern.compile("(?<=[\n\\u0085\\u2028\\u2029])|(?<=\r)(?!\n)");

    private final List<String> shippedLines;
    private final MappingNode shippedRoot;
    private final Map<String, Object> shippedValues;
    private final Collection<String> closed;
    private final Collection<String> never;
    private final List<String> added = new ArrayList<>();
    private final List<String> skipped = new ArrayList<>();
    private final String eol;
    private String text;
    // the parse of text; an insertion moves the lines below it, so it is replaced together with text
    private Node root;
    private Map<String, Object> values;

    /**
     * @param closed sections of the admin's file nothing is added to
     * @param never  paths that are not added at all, nor anything below them
     */
    YamlInsert(String own, String shippedText, Collection<String> closed, Collection<String> never)
            throws BadYamlException {
        String unix = withLastNewline(shippedText.replace("\r\n", "\n"), "\n");
        this.shippedLines = lines(unix);
        this.shippedRoot = compose(unix) instanceof MappingNode root && isBlock(root) ? root : null;
        this.shippedValues = values(parse(unix));
        this.closed = closed;
        this.never = new HashSet<>(never);
        if (shippedRoot != null) {
            addEmptied(shippedRoot, "");
        }
        this.eol = own.contains("\r\n") ? "\r\n" : "\n";
        this.text = withLastNewline(own, eol);
        this.root = compose(text);
        this.values = values(parse(own));
    }

    // a section of which nothing is to be added is not added either
    private boolean addEmptied(MappingNode section, String path) {
        boolean emptied = !section.getValue().isEmpty();
        for (NodeTuple tuple : section.getValue()) {
            String full = path.isEmpty() ? key(tuple) : path + "." + key(tuple);
            if (!never.contains(full) && !(tuple.getValueNode() instanceof MappingNode child && isBlock(child)
                    && addEmptied(child, full))) {
                emptied = false;
            }
        }
        if (emptied && !path.isEmpty()) {
            never.add(path);
        }
        return emptied;
    }

    // a new line can only go below a finished one, and it makes a block scalar's end mark mean one thing
    private static String withLastNewline(String text, String eol) {
        return text.isEmpty() || text.endsWith("\n") ? text : text + eol;
    }

    String text() {
        return text;
    }

    /** The paths that were added, in the shipped file's order. */
    List<String> added() {
        return added;
    }

    /** Paths that are missing but could not be added without rewriting the admin's lines. */
    List<String> skipped() {
        return skipped;
    }

    void run() {
        if (shippedRoot == null) {
            return;
        }
        if (root == null || root instanceof MappingNode own && isBlock(own)) {
            fill(shippedRoot, "");
        }
    }

    private void fill(MappingNode from, String path) {
        List<NodeTuple> tuples = from.getValue();
        for (int i = 0; i < tuples.size(); i++) {
            String key = key(tuples.get(i));
            if (key == null) {
                continue;
            }
            String full = path.isEmpty() ? key : path + "." + key;
            if (atOrUnder(full, never)) {
                continue;
            }
            NodeTuple present = find(own(path), key);
            if (present == null) {
                // the second test: Bukkit also reads "limits.max: 5" on one line as a nested key
                if (!values.containsKey(full) && !insideClosed(full) && !insert(tuples, i, path, full)) {
                    skipped.add(full);
                }
            } else if (tuples.get(i).getValueNode() instanceof MappingNode section && isBlock(section)
                    && present.getValueNode() instanceof MappingNode theirs && !closed.contains(full)) {
                if (isBlock(theirs)) {
                    fill(section, full);
                } else if (!theirs.getValue().isEmpty()) {
                    skipped.addAll(missingUnder(full));
                }
            }
        }
    }

    private MappingNode own(String path) {
        Node node = root;
        if (!path.isEmpty()) {
            // walk by node, as a key may itself contain a dot
            node = descend(node, path);
        }
        return node instanceof MappingNode mapping ? mapping : null;
    }

    // a shipped "levels.two: 2" on one line, where the admin has a levels section that is to stay as it is
    private boolean insideClosed(String path) {
        for (String section : closed) {
            if (path.startsWith(section + ".") && values.containsKey(section)) {
                return true;
            }
        }
        return false;
    }

    private static Node descend(Node node, String path) {
        if (!(node instanceof MappingNode mapping)) {
            return null;
        }
        for (NodeTuple tuple : mapping.getValue()) {
            String key = key(tuple);
            if (path.equals(key)) {
                return tuple.getValueNode();
            }
            if (key != null && path.startsWith(key + ".")) {
                Node found = descend(tuple.getValueNode(), path.substring(key.length() + 1));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // false when it cannot be done; the text is unchanged then
    private boolean insert(List<NodeTuple> tuples, int index, String parent, String full) {
        try {
            return tryInsert(tuples, index, parent, full);
        } catch (RuntimeException odd) {
            return false;   // a missing setting is never worth a plugin that does not start
        }
    }

    private boolean tryInsert(List<NodeTuple> tuples, int index, String parent, String full) {
        Map<String, Object> expected = new LinkedHashMap<>(values);
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, Object> entry : shippedValues.entrySet()) {
            String path = entry.getKey();
            if (path.equals(full) || path.startsWith(full + ".")) {
                if (atOrUnder(path, never)) {
                    continue;
                }
                expected.put(path, entry.getValue());
                keys.add(path);
            }
        }
        if (keys.isEmpty()) {
            // nothing to add for a key without a value; Bukkit renames a key such as "off", which is left out
            return tuples.get(index).getValueNode().getTag().equals(Tag.NULL);
        }
        for (int dot = full.lastIndexOf('.'); dot > 0; dot = full.lastIndexOf('.', dot - 1)) {
            // "a.b: 1" on one line brings the section a with it
            expected.putIfAbsent(full.substring(0, dot), ConfigurationSection.class);
        }
        MappingNode target = own(parent);
        if (target == null && !parent.isEmpty()) {
            return false;
        }
        int indent = target == null || target.getValue().isEmpty() ? 0 : column(target.getValue().get(0));
        List<String> block = block(tuples, index, full, indent);

        List<String> result = lines(text);
        int at = insertAt(target, tuples, index, result);
        result.addAll(at, block);
        String candidate = String.join("", result);
        try {
            if (!values(parse(candidate)).equals(expected)) {
                return false;
            }
        } catch (BadYamlException e) {
            return false;
        }
        text = candidate;
        root = compose(candidate);
        values = expected;
        added.addAll(keys);
        return true;
    }

    // The key's lines in the shipped file with the comment right above it, moved to the admin's indentation.
    private List<String> block(List<NodeTuple> tuples, int index, String full, int indent) {
        NodeTuple tuple = tuples.get(index);
        int first = firstLine(shippedLines, tuples, index);
        int last = lastLine(tuple, shippedLines);
        Set<Integer> cut = new HashSet<>();
        cutNever(tuple.getValueNode(), full, cut);
        int shift = indent - column(tuple);
        List<String> block = new ArrayList<>();
        if (first > 0 && shippedLines.get(first - 1).isBlank()) {
            block.add(eol);
        }
        for (int line = first; line <= last; line++) {
            if (cut.contains(line)) {
                continue;
            }
            String content = shippedLines.get(line).stripTrailing();
            if (content.isEmpty()) {
                block.add(eol);
                continue;
            }
            block.add((shift >= 0 ? " ".repeat(shift) + content
                    : content.substring(Math.min(-shift, indentOf(content)))) + eol);
        }
        return block;
    }

    private void cutNever(Node node, String path, Set<Integer> cut) {
        if (!(node instanceof MappingNode mapping)) {
            return;
        }
        List<NodeTuple> tuples = mapping.getValue();
        for (int i = 0; i < tuples.size(); i++) {
            String full = path + "." + key(tuples.get(i));
            if (never.contains(full)) {
                int line = firstLine(shippedLines, tuples, i);
                int last = lastLine(tuples.get(i), shippedLines);
                while (line <= last || line < shippedLines.size() && shippedLines.get(line).strip().startsWith("#")
                        && indentOf(shippedLines.get(line)) > column(tuples.get(i))) {
                    cut.add(line++);
                }
            } else {
                cutNever(tuples.get(i).getValueNode(), full, cut);
            }
        }
    }

    // After the nearest key that comes before it in the shipped file and that the admin has; else at the end.
    private static int insertAt(MappingNode target, List<NodeTuple> tuples, int index, List<String> lines) {
        if (target == null || target.getValue().isEmpty()) {
            return lines.size();
        }
        List<NodeTuple> theirs = target.getValue();
        int after = theirs.size() - 1;
        for (int i = index - 1; i >= 0; i--) {
            NodeTuple found = find(target, key(tuples.get(i)));
            if (found != null) {
                after = theirs.indexOf(found);
                break;
            }
        }
        NodeTuple previous = theirs.get(after);
        int column = column(previous);
        boolean lastKey = after == theirs.size() - 1;
        boolean list = previous.getValueNode() instanceof SequenceNode;
        int end = lastLine(previous, lines);
        // comments that belong to the key above stay with it: deeper ones, commented-out list entries, and at
        // the end of a section everything still inside the section
        for (int line = end + 1; line < lines.size(); line++) {
            String content = lines.get(line).strip();
            if (content.isEmpty()) {
                continue;
            }
            int depth = indentOf(lines.get(line));
            boolean belongs = depth > column || depth == column && (lastKey || list && content.matches("#\\s*-\\s.*"));
            if (!content.startsWith("#") || !belongs) {
                break;
            }
            end = line;
        }
        return Math.min(end + 1, lines.size());
    }

    private static int firstLine(List<String> lines, List<NodeTuple> tuples, int index) {
        int first = tuples.get(index).getKeyNode().getStartMark().getLine();
        int floor = index == 0 ? -1 : lastLine(tuples.get(index - 1), lines);
        int column = column(tuples.get(index));
        // a deeper comment belongs to the key above
        while (first - 1 > floor && lines.get(first - 1).strip().startsWith("#") && indentOf(lines.get(first - 1)) <= column) {
            first--;
        }
        return first;
    }

    private static int lastLine(NodeTuple tuple, List<String> lines) {
        int keyLine = tuple.getKeyNode().getEndMark().getLine();
        int last = Math.max(keyLine,
                lastLine(tuple.getValueNode(), Collections.newSetFromMap(new IdentityHashMap<>())));
        while (last > keyLine && lines.get(last).isBlank()) {
            last--;   // blank lines below a "|" text
        }
        return last;
    }

    // A block collection's own end mark is where the next token starts, past any comments, so the last line is
    // taken from what is inside it.
    private static int lastLine(Node node, Set<Node> seen) {
        if (!seen.add(node)) {
            return -1;
        }
        if (node instanceof ScalarNode scalar) {
            DumperOptions.ScalarStyle style = scalar.getScalarStyle();
            boolean block = style == DumperOptions.ScalarStyle.LITERAL || style == DumperOptions.ScalarStyle.FOLDED;
            int end = scalar.getEndMark().getLine();
            return block ? end - 1 : end;   // a block scalar ends where the line below it starts
        }
        if (node instanceof MappingNode mapping && isBlock(mapping)) {
            int last = mapping.getStartMark().getLine();
            for (NodeTuple tuple : mapping.getValue()) {
                last = Math.max(last, Math.max(lastLine(tuple.getKeyNode(), seen), lastLine(tuple.getValueNode(), seen)));
            }
            return last;
        }
        if (node instanceof SequenceNode sequence && sequence.getFlowStyle() == DumperOptions.FlowStyle.BLOCK) {
            int last = sequence.getStartMark().getLine();
            for (Node item : sequence.getValue()) {
                last = Math.max(last, lastLine(item, seen));
            }
            return last;
        }
        return node.getEndMark().getLine();
    }

    private List<String> missingUnder(String section) {
        return shippedValues.keySet().stream().filter(path -> path.startsWith(section + ".")
                && !values.containsKey(path) && !atOrUnder(path, never) && !atOrUnder(path, closed)).toList();
    }

    private static boolean isBlock(MappingNode node) {
        return node.getFlowStyle() == DumperOptions.FlowStyle.BLOCK;
    }

    private static int column(NodeTuple tuple) {
        return tuple.getKeyNode().getStartMark().getColumn();
    }

    private static int indentOf(String line) {
        int indent = 0;
        while (indent < line.length() && line.charAt(indent) == ' ') {
            indent++;
        }
        return indent;
    }

    private static String key(NodeTuple tuple) {
        return tuple.getKeyNode() instanceof ScalarNode scalar ? scalar.getValue() : null;
    }

    private static NodeTuple find(MappingNode mapping, String key) {
        if (mapping == null || key == null) {
            return null;
        }
        for (NodeTuple tuple : mapping.getValue()) {
            if (key.equals(key(tuple))) {
                return tuple;
            }
        }
        return null;
    }

    static boolean atOrUnder(String path, Collection<String> sections) {
        for (String section : sections) {
            if (path.equals(section) || path.startsWith(section + ".")) {
                return true;
            }
        }
        return false;
    }

    // With their line endings, so joining them gives the text back. The same line breaks as the parser counts.
    private static List<String> lines(String text) {
        return new ArrayList<>(text.isEmpty() ? List.of() : Arrays.asList(LINE_END.split(text)));
    }

    private static Map<String, Object> values(YamlConfiguration yaml) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String path : yaml.getKeys(true)) {
            Object value = yaml.get(path);
            values.put(path, value instanceof ConfigurationSection ? ConfigurationSection.class : value);
        }
        return values;
    }

    private static YamlConfiguration parse(String text) throws BadYamlException {
        return Yaml.parse(new StringReader(text), "config");
    }

    // null when there is nothing but comments, or when only Bukkit's more lenient reader copes with the file
    private static Node compose(String text) {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(Integer.MAX_VALUE);
        options.setMaxAliasesForCollections(Integer.MAX_VALUE);
        try {
            return new org.yaml.snakeyaml.Yaml(options).compose(new StringReader(text));
        } catch (YAMLException e) {
            return null;
        }
    }
}
