package work.probable.nachschub

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The card page in the assets (docs/app.md "Quiz cards"). */
class LernKitAssetTest {
    private val dir = File("src/main/assets/lernkit")

    @Test fun versionFileIsWhatSyncKitWrites() {
        val version = File(dir, "VERSION")
        assertTrue("assets/lernkit/VERSION is missing", version.isFile)
        // VERSION holds "<semver> <date>"
        assertTrue(version.readText().trim().matches(Regex("""\d+\.\d+\.\d+ \d{4}-\d{2}-\d{2}""")))
    }

    @Test fun cardPageIsTheBuildOfTheVersionFile() {
        // inline.mjs writes the version into card.html as a meta tag; a card.html and VERSION from different
        // builds (one of the two copied by hand) fail here.
        val semver = File(dir, "VERSION").readText().trim().substringBefore(' ')
        val html = File(dir, "card.html").readText()
        assertTrue("card.html is not version $semver",
            html.contains("<meta name=\"lernkit-version\" content=\"$semver\">"))
    }

    @Test fun cardPageIsThereAndExposesTheEntryPoint() {
        val html = File(dir, "card.html")
        assertTrue("assets/lernkit/card.html is missing", html.isFile)
        assertTrue(html.readText().contains("LernKit"))
    }
}
