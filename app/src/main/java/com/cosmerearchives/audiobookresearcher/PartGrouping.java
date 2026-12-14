package com.cosmerearchives.audiobookresearcher;

import java.net.URLDecoder;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides which scanned audio files are parts of one book. Files sharing an album tag belong
 * together; untagged files do when they sit in one folder and differ only by a part number.
 */
final class PartGrouping {
    static final class Item {
        final String uri,title,folderUri,album,artist,track;
        Item(String uri,String title,String folderUri,String album,String artist,String track){
            this.uri=uri;this.title=title;this.folderUri=folderUri;
            this.album=album;this.artist=artist;this.track=track;
        }
    }

    /** One library entry: a book in play order. A lone file is a group of one. */
    static final class Group {
        final String key,name;
        final List<String> uris;
        Group(String key,String name,List<String> uris){this.key=key;this.name=name;this.uris=uris;}
    }

    private static final class FileName {
        final String stem; final int number;
        /** Zero padded or labelled ("Part 2"), so it isn't just a series number like "Mistborn 2". */
        final boolean clearlyPart;
        FileName(String stem,int number,boolean clearlyPart){this.stem=stem;this.number=number;this.clearlyPart=clearlyPart;}
    }

    private static final Pattern NUMBERED=Pattern.compile(
        "^(.*?)(?:(?<![\\p{L}])(part|pt|disc|disk|cd|track)[\\s._-]*|(?<![\\p{L}\\d]))\\(?(\\d{1,3})\\)?$",
        Pattern.CASE_INSENSITIVE);

    private PartGrouping(){}

    static List<Group> group(List<Item> items){
        LinkedHashMap<String,List<Item>> buckets=new LinkedHashMap<>();
        HashMap<String,FileName> names=new HashMap<>();
        HashSet<String> clear=new HashSet<>();
        for(Item item:items){
            String key="single:"+item.uri;
            FileName file=parse(item.uri);
            if(file!=null)names.put(item.uri,file);
            if(!item.album.isEmpty())key="album:"+item.album+"|"+item.artist;
            else if(file!=null&&!item.folderUri.isEmpty()){
                key="parts:"+item.folderUri+"|"+file.stem.toLowerCase(Locale.ROOT);
                if(file.clearlyPart)clear.add(key);
            }
            buckets.computeIfAbsent(key,k->new ArrayList<>()).add(item);
        }
        List<Group> groups=new ArrayList<>();
        for(Map.Entry<String,List<Item>> bucket:buckets.entrySet()){
            String key=bucket.getKey();
            List<Item> parts=bucket.getValue();
            if(key.startsWith("parts:")&&(parts.size()<2||!clear.contains(key))){
                for(Item item:parts)groups.add(new Group("single:"+item.uri,item.title,Collections.singletonList(item.uri)));
                continue;
            }
            parts.sort((a,b)->{
                int byNumber=Integer.compare(number(a,names),number(b,names));
                return byNumber!=0?byNumber:a.title.compareToIgnoreCase(b.title);
            });
            Item first=parts.get(0);
            String name=first.album.isEmpty()?first.title:first.album;
            if(key.startsWith("parts:")){
                name=names.get(first.uri).stem;
                if(name.isEmpty())name=lastSegment(first.folderUri);
            }
            List<String> uris=new ArrayList<>();
            for(Item item:parts)uris.add(item.uri);
            groups.add(new Group(key,name,uris));
        }
        return groups;
    }

    /** Track tag first, then the number in the file name. */
    private static int number(Item item,Map<String,FileName> names){
        try{return Integer.parseInt(item.track.replaceAll("[^0-9].*",""));}
        catch(NumberFormatException ignored){}
        FileName file=names.get(item.uri);
        return file==null?Integer.MAX_VALUE:file.number;
    }

    private static FileName parse(String uri){
        String name=lastSegment(uri);
        int dot=name.lastIndexOf('.');
        if(dot<0)return null;
        Matcher match=NUMBERED.matcher(name.substring(0,dot).trim());
        if(!match.matches())return null;
        String digits=match.group(3);
        String stem=match.group(1).replaceAll("[\\s._(\\[-]+$","").trim();
        return new FileName(stem,Integer.parseInt(digits),match.group(2)!=null||digits.startsWith("0"));
    }

    /** File or folder name inside a document URI such as ".../primary%3ABooks%2FElantris-01.mp3". */
    private static String lastSegment(String uri){
        String path;
        try{path=URLDecoder.decode(uri.replace("+","%2B"),"UTF-8");}
        catch(Exception e){path=uri;}
        return path.substring(Math.max(path.lastIndexOf('/'),path.lastIndexOf(':'))+1);
    }
}
