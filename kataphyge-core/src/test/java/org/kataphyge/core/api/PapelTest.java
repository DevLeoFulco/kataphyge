package org.kataphyge.core.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PapelTest {

    @Test
    void triadeTemExatamenteTresPapeis(){
        assertEquals(3, Papel.values().length);
    }
}
