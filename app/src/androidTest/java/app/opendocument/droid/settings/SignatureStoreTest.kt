package app.opendocument.droid.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import app.opendocument.droid.settings.SignatureStore.Keep
import java.io.File
import org.json.JSONArray
import org.junit.After
import org.junit.Assert
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class SignatureStoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** A folder where the new signature is written first makes that fail, as a full disk does. */
    private val obstacle = File(context.filesDir, "signature.json.new")

    @Before
    @After
    fun forget() {
        obstacle.delete()
        SignatureStore.delete(context)
        SignatureStore.setKeep(context, Keep.DEVICE)
    }

    @Test
    fun aSignatureMovesToWhereItIsKept() {
        Assert.assertTrue(SignatureStore.save(context, signature(1), Keep.DEVICE))
        Assert.assertTrue(SignatureStore.setKeep(context, Keep.BACKUP))

        Assert.assertEquals(Keep.BACKUP, SignatureStore.keep(context))
        Assert.assertEquals(signature(1).toString(), SignatureStore.load(context).toString())
        Assert.assertFalse(File(context.noBackupFilesDir, "signature.json").exists())

        Assert.assertTrue(SignatureStore.save(context, signature(2), Keep.DOCUMENT))
        Assert.assertNull(SignatureStore.load(context))
        Assert.assertFalse(File(context.filesDir, "signature.json").exists())
    }

    @Test
    fun aSignatureThatCannotBeWrittenLeavesTheOneBefore() {
        Assert.assertTrue(SignatureStore.save(context, signature(1), Keep.DEVICE))
        Assert.assertTrue(obstacle.mkdir())

        Assert.assertFalse(SignatureStore.save(context, signature(2), Keep.BACKUP))
        Assert.assertFalse(SignatureStore.setKeep(context, Keep.BACKUP))

        Assert.assertEquals(Keep.DEVICE, SignatureStore.keep(context))
        Assert.assertEquals(signature(1).toString(), SignatureStore.load(context).toString())
    }

    private fun signature(x: Int) = JSONArray().put(JSONArray(listOf(x, 1, 2, 2)))
}
