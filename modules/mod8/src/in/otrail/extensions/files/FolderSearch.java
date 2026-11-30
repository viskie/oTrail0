package in.otrail.extensions.files;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.SftpException;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.BooleanSupplier;

final class FolderSearch {
  static final class Entry {
    final String path, name;
    final boolean directory, link;
    final long bytes, modified;
    Entry(String path,String name,boolean directory,boolean link,long bytes,long modified) {
      this.path=path; this.name=name; this.directory=directory; this.link=link;
      this.bytes=bytes; this.modified=modified;
    }
  }
  interface Source { List<Entry> children(String path) throws Exception; }
  static List<Entry> local(String path) throws IOException {
    File[] files=new File(path).listFiles();
    if(files==null)throw new IOException("Cannot read folder");
    List<Entry> entries=new ArrayList<>(files.length);
    for(File file:files)entries.add(new Entry(file.getAbsolutePath(),file.getName(),file.isDirectory(),
        Files.isSymbolicLink(file.toPath()),file.length(),file.lastModified()));
    return entries;
  }
  static List<Entry> remote(ChannelSftp channel,String path) throws SftpException {
    List<Entry> entries=new ArrayList<>();
    for(ChannelSftp.LsEntry file:channel.ls(RemoteFolders.literal(path))) {
      String name=file.getFilename();
      if(name.equals(".")||name.equals("..")||name.contains("/"))continue;
      entries.add(new Entry((path.endsWith("/")?path:path+"/")+name,name,file.getAttrs().isDir(),
          file.getAttrs().isLink(),file.getAttrs().getSize(),Integer.toUnsignedLong(file.getAttrs().getMTime())*1000));
    }
    return entries;
  }
  final List<Entry> matches=new ArrayList<>();
  int skipped;
  boolean limited;
  void run(String root,String query,Source source,BooleanSupplier cancelled) throws Exception {
    String needle=query.toLowerCase(Locale.ROOT);
    ArrayDeque<String> pending=new ArrayDeque<>();
    pending.add(root);
    while(!pending.isEmpty()&&!cancelled.getAsBoolean()) {
      String path=pending.remove();
      List<Entry> children;
      try {children=source.children(path);}
      catch(Exception error){if(root.equals(path))throw error; skipped++;continue;}
      for(Entry entry:children){
        if(cancelled.getAsBoolean())return;
        if(entry.name.toLowerCase(Locale.ROOT).contains(needle)){
          if(matches.size()==250){limited=true;return;}
          matches.add(entry);
        }
        if(entry.directory&&!entry.link)pending.add(entry.path);
      }
    }
  }
}
