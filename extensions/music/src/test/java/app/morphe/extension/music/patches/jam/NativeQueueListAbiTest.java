package app.morphe.extension.music.patches.jam;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class NativeQueueListAbiTest {
    @Test
    public void nativeListReadsKeepDuplicatePositions() {
        NativeQueueList list = new NativeQueueList();
        Object first = new Object();
        Object second = new Object();
        assertTrue(list.isEmpty());
        list.replace(List.of(first, second, first));
        assertFalse(list.isEmpty());
        assertTrue(list.contains(second));
        assertFalse(list.contains(new Object()));
        assertEquals(0, list.indexOf(first));
        assertEquals(1, list.indexOf(second));
        assertEquals(3, list.size());
        assertSame(first, list.get(2));
    }

    @Test
    public void insertionRetainsAbstractListContract() {
        NativeQueueList list = new NativeQueueList();
        assertThrows(UnsupportedOperationException.class, () -> list.add(0, new Object()));
        assertThrows(UnsupportedOperationException.class, () -> list.addAll(0, List.of(new Object())));
        assertFalse(list.addAll(0, List.of()));
        list.clear();
        assertTrue(list.isEmpty());
    }

    @Test
    public void nativeListStillReturnsIndependentSnapshots() {
        NativeQueueList list = new NativeQueueList();
        Object source = new Object();
        list.replace(List.of(source));
        List<Object> snapshot = list.subList(0, 1);
        list.replace(List.of(new Object()));
        assertSame(source, snapshot.get(0));
        snapshot.clear();
        assertEquals(1, list.size());
    }
}
