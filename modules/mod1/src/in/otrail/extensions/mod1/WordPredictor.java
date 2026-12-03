package in.otrail.extensions.mod1;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline autocomplete for the Debian shell.
 *
 * <p>Personal vocabulary is learned from every fully typed word and command and
 * persisted in the module's private directory. A small built-in English word
 * list and common shell commands provide suggestions before the personal index
 * has anything useful. A {@code dictionary.txt} in the module directory is
 * merged as well. Nothing leaves the phone and no network is used.</p>
 */
final class WordPredictor {
  private static final int MAX_PERSONAL = 6000;
  private static final int MAX_BIGRAMS = 4000;
  private static final int MAX_WORD_FILE = 512 * 1024;
  private static final int MAX_DICTIONARY_FILE = 2 * 1024 * 1024;
  private static final int MIN_WORD = 2;
  private static final int MAX_WORD = 30;

  private static final String BUILTIN =
      "the be to of and a in that have i it for not on with he as you do at this but his by "
      + "from they we say her she or an will my one all would there their what so up out if "
      + "about who get which go me when make can like time no just him know take people into "
      + "year your good some could them see other than then now look only come its over think "
      + "also back after use two how our work first well way even new want because any these "
      + "give day most us is are was were been being has had did does done going gone said says "
      + "made makes making used uses using asked asks help helps need needs try tried keep kept "
      + "start starts stop stops open opens close closes run runs read reads write writes file "
      + "files folder document documents text word words line lines name names path paths root "
      + "home directory user users group groups permission permissions error errors warning "
      + "warnings success failed failure command commands shell terminal input output keyboard "
      + "key keys press pressed type typed typing search find found change changes changed show "
      + "shows hide hidden list lists add added remove removed delete deleted create created "
      + "update updated install installed upgrade upgraded build built test tested run running "
      + "program programs project projects source code system systems service services server "
      + "network phone mobile device devices settings setting option options choose selected "
      + "select small large fast slow quick quickly better best simple easy hard problem "
      + "solution question answer number numbers value values data database local offline "
      + "online private public shared safe secure password security account accounts login "
      + "logout history recent previous next current today tomorrow yesterday morning evening "
      + "night week month year hour minute second seconds today tomorrow please thanks thank "
      + "hello hi yes no okay sure sorry maybe really very much many little few more less most "
      + "least other another same different first last before after during while again once "
      + "always never sometimes often usually already still yet just only even also too not "
      + "and or but if then else when where why how what who which whose whom this that these "
      + "those here there inside outside above below under between around through across "
      + "along near far left right front back top bottom side middle center start end begin "
      + "finish continue pause resume cancel confirm accept reject approve allow deny enable "
      + "disable show hide view views screen screens window windows button buttons menu menus "
      + "click clicks tap taps touch touches scroll scrolls drag drop swipe pinch zoom "
      + "copy paste cut undo redo save saves saved load loads loaded import imports export "
      + "exports share shares send sends sent receive received reply replied message messages "
      + "mail email inbox outbox subject address contact contacts call calls phone number "
      + "photo photos camera picture pictures image images video videos music song songs "
      + "audio sound sounds volume media play pause stop next previous mute louder quieter "
      + "phone tablet laptop computer desktop keyboard mouse trackpad screen monitor display "
      + "battery charger power charge charged charging cable usb bluetooth wireless wired "
      + "connect connected connection disconnect disconnected pair paired pairing scan "
      + "scanner device devices available unavailable signal signals strength status "
      + "update updates version versions release releases stable beta nightly package "
      + "package manager repository repositories download downloads upload uploads "
      + "internet web website browser page pages link links url http https socket port "
      + "linux debian ubuntu android termux shell bash zsh sh script scripts command "
      + "commands terminal console prompt line lines argument arguments option options flag "
      + "flags compile compiler build builder source sources target target output input "
      + "git github commit commits branch branches merge pull push clone remote origin "
      + "ls cd pwd cat echo mkdir rmdir rm cp mv touch chmod chown chgrp find grep sed awk "
      + "head tail less more sort uniq wc tee xargs tar gzip unzip zip curl wget ssh scp "
      + "apt apt-get dpkg sudo su whoami id date cal df du free ps kill top htop man info "
      + "which whereis locate history clear exit logout reboot shutdown sleep wait env "
      + "export set unset alias unalias source test true false yes no nano vim vi emacs "
      + "python python3 pip node npm javac java kotlin gradle make cmake gcc g++ clang "
      + "docker podman systemctl service journalctl mount umount disk space memory "
      + "process processes running installed available version help usage argument option";

  private final File wordsFile;
  private final File nextFile;
  private final Map<String, Integer> personal = new LinkedHashMap<>();
  private final Map<String, Integer> next = new HashMap<>();
  private final Set<String> dictionary = new HashSet<>();
  private long lastSave;
  private int learned;

  WordPredictor(File directory) {
    wordsFile = new File(directory, "words.tsv");
    nextFile = new File(directory, "next.tsv");
    for (String word : BUILTIN.split("\\s+")) {
      if (valid(word)) dictionary.add(word.toLowerCase(Locale.US));
    }
    loadDictionary(new File(directory, "dictionary.txt"));
    loadDictionary(new File("/system/usr/share/dict/words"));
    loadDictionary(new File("/usr/share/dict/words"));
    loadPersonal();
    loadNext();
  }

  // ------------------------------------------------------------------ learning

  void learn(String sentence) {
    if (sentence == null || sentence.isEmpty() || sentence.length() > 4000) return;
    List<String> words = new ArrayList<>();
    StringBuilder word = new StringBuilder();
    for (int index = 0; index < sentence.length(); index++) {
      char character = sentence.charAt(index);
      if (Character.isLetterOrDigit(character) || character == '\'' || character == '-'
          || character == '_') {
        word.append(Character.toLowerCase(character));
      } else if (word.length() > 0) {
        add(word.toString());
        words.add(word.toString());
        word.setLength(0);
      }
    }
    if (word.length() > 0) {
      add(word.toString());
      words.add(word.toString());
    }
    for (int index = 1; index < words.size(); index++) {
      addNext(words.get(index - 1), words.get(index));
    }
    learned += words.size();
    maybeSave();
  }

  void learnWord(String word) {
    if (word == null) return;
    String clean = clean(word);
    if (!valid(clean)) return;
    add(clean);
    learned++;
    maybeSave();
  }

  private void add(String word) {
    if (!valid(word)) return;
    Integer count = personal.get(word);
    if (count != null) {
      personal.put(word, count + 1);
    } else if (personal.size() < MAX_PERSONAL) {
      personal.put(word, 1);
    }
  }

  private void addNext(String previous, String word) {
    if (!valid(previous) || !valid(word)) return;
    String key = previous + "\u0000" + word;
    Integer count = next.get(key);
    if (count != null) {
      next.put(key, count + 1);
    } else if (next.size() < MAX_BIGRAMS) {
      next.put(key, 1);
    }
  }

  // ------------------------------------------------------------------ suggestions

  static String prefix(String line) {
    return prefix(line, line == null ? 0 : line.length());
  }

  static String prefix(String line, int cursor) {
    if (line == null || line.isEmpty() || cursor <= 0) return "";
    int end = Math.min(cursor, line.length());
    while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) return "";
    int start = end;
    while (start > 0 && isWordChar(line.charAt(start - 1))) start--;
    if (start == end) return "";
    String prefix = line.substring(start, end);
    if (prefix.isEmpty() || !Character.isLetter(prefix.charAt(0))) return "";
    return prefix;
  }

  static String previousWord(String line) {
    return previousWord(line, line == null ? 0 : line.length());
  }

  static String previousWord(String line, int cursor) {
    if (line == null || line.isEmpty() || cursor <= 0) return "";
    int end = Math.min(cursor, line.length());
    while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) end--;
    int start = end;
    while (start > 0 && isWordChar(line.charAt(start - 1))) start--;
    return line.substring(start, end).toLowerCase(Locale.US);
  }

  List<String> suggest(String line, int limit) {
    return suggest(line, line == null ? 0 : line.length(), limit);
  }

  List<String> suggest(String line, int cursor, int limit) {
    if (line == null || line.length() > 2000 || limit <= 0) return Collections.emptyList();
    String prefix = prefix(line, cursor);
    Map<String, Integer> scores = new HashMap<>();
    if (prefix.isEmpty()) {
      String previous = previousWord(line, cursor);
      if (previous.isEmpty()) return Collections.emptyList();
      String marker = previous + "\u0000";
      for (Map.Entry<String, Integer> entry : next.entrySet()) {
        if (!entry.getKey().startsWith(marker)) continue;
        String word = entry.getKey().substring(marker.length());
        if (!valid(word)) continue;
        scores.put(word, entry.getValue() * 8);
      }
    } else {
      String lower = prefix.toLowerCase(Locale.US);
      for (Map.Entry<String, Integer> entry : personal.entrySet()) {
        String word = entry.getKey();
        if (!word.startsWith(lower) || word.equalsIgnoreCase(prefix)) continue;
        scores.put(word, entry.getValue() * 8);
      }
      for (String word : dictionary) {
        if (!word.startsWith(lower) || word.equalsIgnoreCase(prefix)) continue;
        Integer score = scores.get(word);
        scores.put(word, (score == null ? 0 : score) + 1);
      }
    }
    if (scores.isEmpty()) return Collections.emptyList();
    List<Map.Entry<String, Integer>> ranked = new ArrayList<>(scores.entrySet());
    Collections.sort(ranked, new Comparator<Map.Entry<String, Integer>>() {
      @Override public int compare(Map.Entry<String, Integer> left,
          Map.Entry<String, Integer> right) {
        int order = Integer.compare(right.getValue(), left.getValue());
        if (order != 0) return order;
        order = Integer.compare(left.getKey().length(), right.getKey().length());
        if (order != 0) return order;
        return left.getKey().compareTo(right.getKey());
      }
    });
    List<String> result = new ArrayList<>();
    for (int index = 0; index < ranked.size() && index < limit; index++) {
      String word = ranked.get(index).getKey();
      if (!prefix.isEmpty() && Character.isUpperCase(prefix.charAt(0))) {
        word = Character.toUpperCase(word.charAt(0)) + word.substring(1);
      }
      result.add(word);
    }
    return result;
  }

  void save() {
    if (System.currentTimeMillis() - lastSave < 1000 && learned < 20) return;
    lastSave = System.currentTimeMillis();
    learned = 0;
    write(wordsFile, personal, "word\tcount\n");
    write(nextFile, next, "previous\tnext\tcount\n");
  }

  private void maybeSave() {
    if (learned >= 20 || System.currentTimeMillis() - lastSave > 3000) save();
  }

  // ------------------------------------------------------------------ persistence

  private void loadPersonal() {
    BufferedReader reader = null;
    try {
      reader = new BufferedReader(new InputStreamReader(new FileInputStream(wordsFile), "UTF-8"));
      String line;
      int count = 0;
      while ((line = reader.readLine()) != null && count < MAX_PERSONAL * 2) {
        count++;
        int tab = line.indexOf('\t');
        if (tab <= 0) continue;
        String word = line.substring(0, tab);
        if (!valid(word)) continue;
        try {
          personal.put(word, Integer.parseInt(line.substring(tab + 1).trim()));
        } catch (NumberFormatException ignored) {
          // Ignore a malformed line; the rest of the vocabulary still loads.
        }
      }
    } catch (Exception ignored) {
      // First run or unreadable file: the built-in dictionary is used.
    } finally {
      close(reader);
    }
  }

  private void loadNext() {
    BufferedReader reader = null;
    try {
      reader = new BufferedReader(new InputStreamReader(new FileInputStream(nextFile), "UTF-8"));
      String line;
      int count = 0;
      while ((line = reader.readLine()) != null && count < MAX_BIGRAMS * 2) {
        count++;
        String[] parts = line.split("\t");
        if (parts.length < 3) continue;
        if (!valid(parts[0]) || !valid(parts[1])) continue;
        try {
          next.put(parts[0] + "\u0000" + parts[1], Integer.parseInt(parts[2].trim()));
        } catch (NumberFormatException ignored) {
          // Ignore a malformed line; the rest of the grammar still loads.
        }
      }
    } catch (Exception ignored) {
      // First run or unreadable file: no learned next-word grammar yet.
    } finally {
      close(reader);
    }
  }

  private void loadDictionary(File file) {
    if (file == null || !file.isFile() || file.length() <= 0
        || file.length() > MAX_DICTIONARY_FILE) return;
    BufferedReader reader = null;
    try {
      reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
      String line;
      int count = 0;
      while ((line = reader.readLine()) != null && count < 60000) {
        count++;
        for (String word : line.split("\\s+")) {
          String clean = clean(word);
          if (valid(clean)) dictionary.add(clean);
        }
      }
    } catch (Exception ignored) {
      // External dictionaries are optional; the built-in list still works.
    } finally {
      close(reader);
    }
  }

  private static void write(File file, Map<String, Integer> values, String header) {
    OutputStreamWriter writer = null;
    try {
      writer = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
      writer.write(header);
      int written = 0;
      for (Map.Entry<String, Integer> entry : values.entrySet()) {
        if (written++ > MAX_PERSONAL) break;
        writer.write(entry.getKey().replace('\t', ' '));
        writer.write('\t');
        writer.write(Integer.toString(entry.getValue()));
        writer.write('\n');
      }
    } catch (Exception ignored) {
      // A full or read-only private directory must not break typing.
    } finally {
      try {
        if (writer != null) writer.close();
      } catch (Exception ignored) {
        // Ignore close failures on read-only storage.
      }
    }
  }

  private static void close(BufferedReader reader) {
    try {
      if (reader != null) reader.close();
    } catch (Exception ignored) {
      // Ignore close failures on unreadable storage.
    }
  }

  // ------------------------------------------------------------------ helpers

  private static String clean(String word) {
    if (word == null) return "";
    int start = 0;
    int end = word.length();
    while (start < end && !Character.isLetterOrDigit(word.charAt(start))) start++;
    while (end > start && !Character.isLetterOrDigit(word.charAt(end - 1))
        && word.charAt(end - 1) != '\'' && word.charAt(end - 1) != '-') end--;
    String clean = word.substring(start, end).toLowerCase(Locale.US);
    return clean.length() <= MAX_WORD ? clean : "";
  }

  private static boolean valid(String word) {
    if (word == null) return false;
    if (word.length() < MIN_WORD || word.length() > MAX_WORD) return false;
    if (!Character.isLetter(word.charAt(0))) return false;
    for (int index = 0; index < word.length(); index++) {
      char character = word.charAt(index);
      if (!Character.isLetter(character) && character != '\'' && character != '-'
          && character != '_') {
        return false;
      }
    }
    return true;
  }

  private static boolean isWordChar(char character) {
    return Character.isLetterOrDigit(character) || character == '\'' || character == '-'
        || character == '_';
  }
}
