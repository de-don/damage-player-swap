package io.github.dedon.damageplayerswap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The main classes (everything a dedicated server loads) never name a client-only class, Mod Menu or
 * Cloth Config: on a server such a reference throws {@code NoClassDefFoundError}. The compiler already
 * keeps Mod Menu and Cloth out of main (they are client compile-only); this also catches Minecraft's own
 * client classes, which the merged dev jar would let main compile against. Checked on the compiled class
 * files: a class reference is a UTF-8 entry like {@code net/minecraft/client/Minecraft} in the constant pool.
 */
class ServerSideClassesTest {
	private static final List<String> FORBIDDEN = List.of(
			"net/minecraft/client/", "com/mojang/blaze3d/", "me/shedaniel/", "com/terraformersmc/",
			"net/fabricmc/fabric/api/client/", "io/github/dedon/damageplayerswap/client/");

	private static Path mainClasses() throws Exception {
		return Path.of(DamagePlayerSwap.class.getProtectionDomain().getCodeSource().getLocation().toURI());
	}

	@Test
	void mainClassesReferNoClientClasses() throws Exception {
		Path root = mainClasses();
		assertTrue(Files.isDirectory(root), "expected the main classes as a directory, got " + root);
		List<String> problems = new ArrayList<>();
		int classes = 0;
		try (Stream<Path> files = Files.walk(root)) {
			for (Path file : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
				classes++;
				// ISO-8859-1 keeps every byte as one char, so ASCII names are found as they are.
				String bytes = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
				for (String name : FORBIDDEN) {
					if (bytes.contains(name)) {
						problems.add(root.relativize(file) + " refers to " + name);
					}
				}
			}
		} catch (IOException e) {
			throw new AssertionError("cannot read " + root, e);
		}
		assertTrue(classes > 10, "only " + classes + " main classes found in " + root);
		assertTrue(problems.isEmpty(), String.join("\n", problems));
	}

	@Test
	void clientClassesAreNotInTheMainOutput() throws Exception {
		assertTrue(!Files.exists(mainClasses().resolve("io/github/dedon/damageplayerswap/client")),
				"client classes were compiled into the main source set");
	}
}
