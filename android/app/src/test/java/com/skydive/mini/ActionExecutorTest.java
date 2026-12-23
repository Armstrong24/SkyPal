package com.skydive.mini;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ActionExecutorTest {

    @Test
    public void searchHintsAreRecognised() {
        assertTrue(ActionExecutor.isSearchFieldHint("Search"));
        assertTrue(ActionExecutor.isSearchFieldHint("search box"));
        assertTrue(ActionExecutor.isSearchFieldHint("Find flights"));
        assertTrue(ActionExecutor.isSearchFieldHint("Query"));
        assertTrue(ActionExecutor.isSearchFieldHint("q"));
    }

    @Test
    public void nonSearchHintsDoNotAutoSubmit() {
        assertFalse(ActionExecutor.isSearchFieldHint(""));
        assertFalse(ActionExecutor.isSearchFieldHint(null));
        assertFalse(ActionExecutor.isSearchFieldHint("Message"));
        assertFalse(ActionExecutor.isSearchFieldHint("Type a message"));
        assertFalse(ActionExecutor.isSearchFieldHint("Email address"));
        assertFalse(ActionExecutor.isSearchFieldHint("Searchlight settings"));
    }

    @Test
    public void dangerousTapWordsAreGuarded() {
        assertTrue(ActionExecutor.isDangerousTap("Send"));
        assertTrue(ActionExecutor.isDangerousTap("pay now"));
        assertTrue(ActionExecutor.isDangerousTap("Place order"));
        assertFalse(ActionExecutor.isDangerousTap("sending off the lights"));
        assertFalse(ActionExecutor.isDangerousTap("Open settings"));
        assertFalse(ActionExecutor.isDangerousTap(""));
        assertFalse(ActionExecutor.isDangerousTap(null));
    }
}
