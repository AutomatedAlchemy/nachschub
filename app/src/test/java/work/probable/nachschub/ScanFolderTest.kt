package work.probable.nachschub

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanFolderTest {
    @Test fun skippedFolders() {
        assertTrue(MediaRepo.skipFolder("secure"))
        assertTrue(MediaRepo.skipFolder("Secure"))
        assertTrue(MediaRepo.skipFolder(".stversions"))
        assertFalse(MediaRepo.skipFolder("space"))
        assertFalse(MediaRepo.skipFolder("securex"))
    }
}
