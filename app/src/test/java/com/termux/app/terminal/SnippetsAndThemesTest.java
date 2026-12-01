package com.termux.app.terminal;

import org.junit.Assert;
import org.junit.Test;

import java.io.StringReader;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;

public class SnippetsAndThemesTest {

    @Test
    public void testSnippetParsing() {
        Assert.assertNull(CommandSnippets.parseLine(""));
        Assert.assertNull(CommandSnippets.parseLine("   "));
        Assert.assertNull(CommandSnippets.parseLine("# comment: not a snippet"));

        CommandSnippets.Snippet labelled = CommandSnippets.parseLine("Update packages: pkg update && pkg upgrade");
        Assert.assertNotNull(labelled);
        Assert.assertEquals("Update packages", labelled.label);
        Assert.assertEquals("pkg update && pkg upgrade", labelled.command);

        CommandSnippets.Snippet plain = CommandSnippets.parseLine("  ls -la  ");
        Assert.assertNotNull(plain);
        Assert.assertEquals("ls -la", plain.label);
        Assert.assertEquals("ls -la", plain.command);

        // ": " inside a command is not a label separator when the prefix contains shell syntax.
        CommandSnippets.Snippet shell = CommandSnippets.parseLine("echo \"time: now\" | cat");
        Assert.assertNotNull(shell);
        Assert.assertEquals("echo \"time: now\" | cat", shell.command);

        Assert.assertEquals("Update packages: pkg update", new CommandSnippets.Snippet("Update packages", "pkg update").toLine());
        Assert.assertEquals("ls", new CommandSnippets.Snippet("ls", "ls").toLine());
    }

    @Test
    public void testThemesAreValid() throws Exception {
        Pattern color = Pattern.compile("#[0-9a-f]{6}");
        Set<String> names = new HashSet<>();
        names.add(TerminalThemes.DEFAULT_THEME_NAME);
        for (TerminalThemes.Theme theme : TerminalThemes.getThemes()) {
            Assert.assertTrue("Duplicate theme " + theme.name, names.add(theme.name));
            Assert.assertTrue(theme.name, color.matcher(theme.background).matches());
            Assert.assertTrue(theme.name, color.matcher(theme.foreground).matches());
            Assert.assertTrue(theme.name, color.matcher(theme.cursor).matches());
            for (String c : theme.colors) Assert.assertTrue(theme.name + " " + c, color.matcher(c).matches());

            String properties = theme.toProperties();
            Assert.assertTrue(properties.startsWith(TerminalThemes.MARKER + theme.name + "\n"));
            Properties parsed = new Properties();
            parsed.load(new StringReader(properties));
            Assert.assertEquals(theme.background, parsed.getProperty("background"));
            Assert.assertEquals(theme.colors[15], parsed.getProperty("color15"));
            Assert.assertEquals(19, parsed.size());
        }
        Assert.assertEquals(TerminalThemes.getThemes().size() + 1, TerminalThemes.getThemeNames().length);
        Assert.assertEquals(TerminalThemes.DEFAULT_THEME_NAME, TerminalThemes.getThemeNames()[0]);
    }

}
