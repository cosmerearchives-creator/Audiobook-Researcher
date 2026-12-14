package com.cosmerearchives.audiobookresearcher;

import static org.junit.Assert.assertEquals;

import java.util.*;
import org.junit.Test;

public class PartGroupingTest {
    private static final String FOLDER="content://tree/document/primary%3ABooks%2FElantris";

    private static PartGrouping.Item file(String name){
        return new PartGrouping.Item(FOLDER+"%2F"+name.replace(" ","%20"),name,FOLDER,"","","");
    }

    private static List<PartGrouping.Group> group(String... names){
        List<PartGrouping.Item> items=new ArrayList<>();
        for(String name:names)items.add(file(name));
        return PartGrouping.group(items);
    }

    @Test public void untaggedNumberedFilesBecomeOneBookInOrder(){
        List<PartGrouping.Group> groups=group("Elantris-10.mp3","Elantris-02.mp3","Elantris-01.mp3");
        assertEquals(1,groups.size());
        assertEquals("Elantris",groups.get(0).name);
        assertEquals(file("Elantris-01.mp3").uri,groups.get(0).uris.get(0));
        assertEquals(file("Elantris-10.mp3").uri,groups.get(0).uris.get(2));
    }

    @Test public void labelledPartsGroupWithoutZeroPadding(){
        List<PartGrouping.Group> groups=group("Warbreaker (Part 1).m4b","Warbreaker (Part 2).m4b");
        assertEquals(1,groups.size());
        assertEquals("Warbreaker",groups.get(0).name);
    }

    @Test public void numberOnlyFilesTakeTheFolderName(){
        List<PartGrouping.Group> groups=group("01.mp3","02.mp3");
        assertEquals(1,groups.size());
        assertEquals("Elantris",groups.get(0).name);
    }

    @Test public void separateBooksStaySeparate(){
        assertEquals(2,group("The Emperor's Soul.mp3","The Hope of Elantris.mp3").size());
        assertEquals(2,group("Mistborn 1.m4b","Mistborn 2.m4b").size());
        assertEquals(1,group("Elantris-01.mp3").size());
        assertEquals("Elantris-01.mp3",group("Elantris-01.mp3").get(0).name);
    }

    @Test public void albumTagStillWins(){
        List<PartGrouping.Group> groups=PartGrouping.group(Arrays.asList(
            new PartGrouping.Item("a","Two",FOLDER,"Dawnshard","Sanderson","2/2"),
            new PartGrouping.Item("b","One",FOLDER,"Dawnshard","Sanderson","1/2")));
        assertEquals(1,groups.size());
        assertEquals("album:Dawnshard|Sanderson",groups.get(0).key);
        assertEquals(Arrays.asList("b","a"),groups.get(0).uris);
    }
}
