package com.example.beacraft.utils;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GameNoticesTest {

    @AfterEach
    void forget() {
        GameNotices.clear();
    }

    @Test
    @DisplayName("only what was said after the click, each line once")
    void sinceTheClick() {
        GameNotices.heard("Scopa joined the game", 100);
        GameNotices.heard("You can sleep only at night", 200);
        GameNotices.heard("You can sleep only at night", 210);
        assertEquals(List.of("You can sleep only at night"), GameNotices.since(150, 2));
        assertEquals(" The game says: \"You can sleep only at night\".",
                GameNotices.said(GameNotices.since(150, 2)));
    }

    @Test
    @DisplayName("nothing said is no words at all")
    void silence() {
        GameNotices.heard("   ", 300);
        assertEquals("", GameNotices.said(GameNotices.since(0, 2)));
    }

    @Test
    @DisplayName("the newest lines win when there are too many")
    void newest() {
        GameNotices.heard("a", 1);
        GameNotices.heard("b", 2);
        GameNotices.heard("c", 3);
        assertEquals(List.of("b", "c"), GameNotices.since(0, 2));
    }
}
