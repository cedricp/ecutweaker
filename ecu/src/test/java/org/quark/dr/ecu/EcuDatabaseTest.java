package org.quark.dr.ecu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Scanner;

public class EcuDatabaseTest {
    private static final String UCH_SUPPLIER = "CONTINENTAL AUTOMOTIVE\u00de\u00deSWEET400 Renault HighLine 433MHz"
            + "\u00de\u00de\u00de\u00de\u00de\u00de\u00de\u00de";

    private static EcuDatabase.EcuInfo info(String href, String protocol, String... ident) {
        EcuDatabase.EcuIdent ecuIdent = new EcuDatabase.EcuIdent();
        ecuIdent.diagnostic_version = ident[0];
        ecuIdent.supplier_code = ident[1];
        ecuIdent.soft_version = ident[2];
        ecuIdent.version = ident[3];
        EcuDatabase.EcuInfo info = new EcuDatabase.EcuInfo();
        info.href = href;
        info.protocol = protocol;
        info.addressId = 0x26;
        info.ecuIdents = new EcuDatabase.EcuIdent[]{ecuIdent};
        return info;
    }

    private static ArrayList<EcuDatabase.EcuInfo> identify(String diag, String supplier, String soft, String version,
                                                           EcuDatabase.EcuInfo... infos) {
        EcuDatabase.EcuIdentifierNew read = new EcuDatabase.EcuIdentifierNew();
        read.diag_version = diag;
        read.supplier = Ecu.stringToHex(supplier);
        read.soft_version = Ecu.stringToHex(soft);
        read.version = Ecu.stringToHex(version);
        read.addr = 0x26;
        HashMap<Integer, ArrayList<EcuDatabase.EcuInfo>> database = new HashMap<>();
        for (EcuDatabase.EcuInfo info : infos)
            database.computeIfAbsent(info.addressId, k -> new ArrayList<>()).add(info);
        return EcuDatabase.identifyNewEcu(read, database);
    }

    @Test
    public void every_address_of_every_project_has_matching_ids() throws Exception {
        EcuDatabase database = new EcuDatabase();
        Scanner file = new Scanner(getClass().getClassLoader().getResourceAsStream("projects.json"), "UTF-8");
        JSONObject projects = new JSONObject(file.useDelimiter("\\A").next()).getJSONObject("projects");
        for (Iterator<String> names = projects.keys(); names.hasNext(); ) {
            JSONObject project = projects.getJSONObject(names.next());
            database.buildMaps(project.getString("code"));
            for (String map : new String[]{"dnat", "dnat_ext"}) {
                for (Iterator<String> keys = project.getJSONObject(map).keys(); keys.hasNext(); ) {
                    int id = Integer.parseInt(keys.next(), 16);
                    // Same choice as MainActivity.initBus()
                    String tx = database.getTxAddressById(id), rx = database.getRxAddressById(id);
                    if (tx == null || rx == null) {
                        tx = database.getTxExtAddressById(id);
                        rx = database.getRxExtAddressById(id);
                    }
                    String where = project.getString("code") + " " + Integer.toHexString(id);
                    assertNotNull(where, tx);
                    assertNotNull(where, rx);
                    assertEquals(where, tx.length(), rx.length());
                }
            }
        }
    }

    @Test
    public void addresses_of_both_kinds() {
        EcuDatabase database = new EcuDatabase();
        assertEquals("7E0", database.getTxAddressById(0x7A));
        assertEquals("7E8", database.getRxAddressById(0x7A));
        assertNull(database.getRxAddressById(0xD2));
        assertEquals("18DAD2F1", database.getTxExtAddressById(0xD2));
        assertEquals("18DAF1D2", database.getRxExtAddressById(0xD2));
    }

    @Test
    public void exact_match() {
        EcuDatabase.EcuInfo other = info("other", "CAN", "149", UCH_SUPPLIER, "143312", "1010");
        EcuDatabase.EcuInfo right = info("right", "CAN", "149", UCH_SUPPLIER, "143312", "1016");
        ArrayList<EcuDatabase.EcuInfo> found = identify("95", UCH_SUPPLIER, "143312\0\0", "1016    ", other, right);
        assertEquals(1, found.size());
        assertEquals("right", found.get(0).href);
        assertTrue(found.get(0).exact_match);
    }

    @Test
    public void supplier_made_of_ff_bytes() {
        String supplier = new String(new char[64]).replace('\0', '\u00ff');
        EcuDatabase.EcuInfo miu = info("miu", "CAN", "20", supplier, "SW04.00", "TC02.07");
        assertTrue(identify("14", supplier, "SW04.00", "TC02.07", miu).get(0).exact_match);
    }

    @Test
    public void other_version_is_only_a_partial_match() {
        EcuDatabase.EcuInfo ecu = info("ecu", "CAN", "008", "VDO", "F188", "0426");
        ArrayList<EcuDatabase.EcuInfo> found = identify("08", "VDO\u00ff\u00ff", "F188", "0400", ecu);
        assertEquals(1, found.size());
        assertFalse(found.get(0).exact_match);
    }

    @Test
    public void file_at_another_address() {
        EcuDatabase.EcuInfo elsewhere = info("elsewhere", "CAN", "1", "BOSCH", "D001", "5000");
        elsewhere.addressId = 0x15;
        EcuDatabase.EcuInfo here = info("here", "CAN", "1", "BOSCH", "D001", "5000");
        assertEquals("elsewhere", identify("01", "BOSCH", "D001", "5000", elsewhere).get(0).href);
        ArrayList<EcuDatabase.EcuInfo> found = identify("01", "BOSCH", "D001", "5000", elsewhere, here);
        assertEquals(1, found.size());
        assertEquals("here", found.get(0).href);
        // A file at another address is never an approximate match
        assertTrue(identify("01", "BOSCH", "D001", "4000", elsewhere).isEmpty());
    }

    @Test
    public void exact_casing_first() {
        EcuDatabase.EcuInfo lower = info("lower", "CAN", "12", "lear", "0C30", "0402");
        EcuDatabase.EcuInfo upper = info("upper", "CAN", "12", "LEAR", "0C30", "0402");
        assertEquals("lower", identify("0C", "LEAR", "0C30", "0402", lower).get(0).href);
        ArrayList<EcuDatabase.EcuInfo> found = identify("0C", "LEAR", "0C30", "0402", lower, upper);
        assertEquals(1, found.size());
        assertEquals("upper", found.get(0).href);
    }

    @Test
    public void every_file_with_the_same_ident_is_listed() {
        assertEquals(2, identify("01", "VDO", "F188", "0400", info("a", "CAN", "1", "VDO", "F188", "0400"),
                info("b", "CAN", "1", "VDO", "F188", "0400")).size());
    }

    @SuppressWarnings("unchecked")
    @Test
    public void old_identification() throws Exception {
        EcuDatabase database = new EcuDatabase();
        java.lang.reflect.Field field = EcuDatabase.class.getDeclaredField("m_ecuInfo");
        field.setAccessible(true);
        ArrayList<EcuDatabase.EcuInfo> infos = new ArrayList<>(Arrays.asList(
                info("only", "CAN", "4", "213", "00A5", "8300"),
                info("bad", "CAN", "", "213", "00A5", "ZZZZ")));
        ((HashMap<Integer, ArrayList<EcuDatabase.EcuInfo>>) field.get(database)).put(0x26, infos);
        EcuDatabase.EcuInfo exact = database.identifyOldEcu(0x26, "213", "00A5", "8300", 4);
        assertEquals("only", exact.href);
        assertTrue(exact.exact_match);
        // A single candidate with another version, and a bad entry, must not throw
        EcuDatabase.EcuInfo approximate = database.identifyOldEcu(0x26, "213", "00A5", "8301", 4);
        assertEquals("only", approximate.href);
        assertFalse(approximate.exact_match);
        assertNull(database.identifyOldEcu(0x26, "999", "00A5", "8300", 4));
    }

    @Test
    public void no_match() {
        EcuDatabase.EcuInfo ecu = info("ecu", "CAN", "8", "VDO", "F188", "0400");
        assertTrue(identify("09", "VDO", "F188", "0400", ecu).isEmpty());
        assertTrue(identify("08", "BOSCH", "F188", "0400", ecu).isEmpty());
        assertTrue(identify("08", "VDO", "F188", "0400", info("kwp", "KWP2000", "8", "VDO", "F188", "0400")).isEmpty());
    }

    @Test
    public void unknown_address_is_not_an_error() {
        assertTrue(EcuDatabase.identifyNewEcu(new EcuDatabase.EcuIdentifierNew(), new HashMap<>()).isEmpty());
        assertTrue(new EcuDatabase().identifyNewEcu(new EcuDatabase.EcuIdentifierNew()).isEmpty());
    }
}
