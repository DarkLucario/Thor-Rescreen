package com.thor.fix120hz;

import static com.thor.fix120hz.AppTests.check;
import static com.thor.fix120hz.AppTests.checkValid;
import static com.thor.fix120hz.AppTests.panels;
import static com.thor.fix120hz.AppTests.prefs;
import static com.thor.fix120hz.AppTests.slide;
import static com.thor.fix120hz.AppTests.softwarePanels;
import static com.thor.fix120hz.AppTests.state;

import com.thor.fix120hz.access.RootScripts;
import com.thor.fix120hz.curve.Panel;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** What only software curves have. */
final class SoftwareTests {
    /** Software only takes light away: no slider or edit makes a gray brighter than factory. */
    static void testSoftwareNeverGoesAboveFactory() {
        Random r = new Random(3);
        for (Panel p : softwarePanels()) {
            check(p.isStock(), "a new software curve changes the picture");
            for (int n = 0; n < 400; n++) {
                if (r.nextBoolean()) slide(p, 1 + r.nextInt(12), r.nextInt(101));
                else p.movePoint(r.nextInt(3), 1 + r.nextInt(33), r.nextFloat() * 130, r.nextBoolean());
                checkValid(p);
                for (int i = 0; i < p.stock.length; i++) check(p.curve()[i] <= p.stock[i], "point " + i + " is above factory");
            }
        }
    }

    /** The picture controls belong to the software curve: they undo, reset, and are saved with it, and leave it alone. */
    static void testPictureControls() {
        for (Panel p : softwarePanels()) {
            int[] curve = p.curve();
            p.pushUndo();
            slide(p, Panel.PICTURE + 2, 80);
            check(p.picture()[2] == 80 && !p.isStock() && Arrays.equals(p.curve(), curve), "Color did not move by itself");
            String edited = state(p);
            Map<String, Object> disk = new HashMap<>();
            p.save(prefs(disk).edit());
            Panel restarted = Panel.software(p.top);
            restarted.load(prefs(disk));
            check(state(restarted).equals(edited), "a restart lost the picture controls");
            p.pushUndo();
            p.reset();
            check(p.isStock(), "Stock left the picture controls");
            check(p.undo() && state(p).equals(edited), "Undo after Stock");
            check(p.undo() && p.isStock(), "Undo after a picture control");
        }
        for (Panel p : panels()) check(!p.hasSlider(Panel.PICTURE) && p.hasSlider(Panel.ALL), "a panel curve has picture controls");
    }

    static void testSoftwareProfiles() {
        Panel top = Panel.software(true), bottom = Panel.software(false);
        slide(top, 7, 60);
        slide(top, Panel.PICTURE, 30);
        String text = RootScripts.softwareProfile(top), edited = state(top);
        top.reset();
        top.setSoftwareValues(RootScripts.parseSoftwareProfile(text, top));
        check(state(top).equals(edited), "a software profile reads differently");
        check(RootScripts.parseSoftwareProfile(text.replaceAll("( \\d+){5}\n$", "\n"), top).length == 102, "a profile without picture controls");
        check(RootScripts.parseSoftwareProfile(text, bottom) == null, "the Top's profile loaded on the Bottom");
        for (String bad : new String[]{"", text + "x\n", text.replaceFirst("\n0 ", "\n2000 "), text.replaceFirst("\n0 ", "\n"), RootScripts.profile(Panel.top(), "a.sh")}) {
            check(RootScripts.parseSoftwareProfile(bad, top) == null, "accepted a bad profile");
        }
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Panel p : new Panel[]{top, bottom, Panel.top(), Panel.bottom120(), Panel.bottom60()}) names.add(RootScripts.profileName(p, 1));
        check(names.size() == 5, "two curves share a profile file");
    }
}
