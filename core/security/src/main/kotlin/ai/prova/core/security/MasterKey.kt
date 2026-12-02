package ai.prova.core.security

import com.google.crypto.tink.Aead
import com.google.crypto.tink.integration.android.AndroidKeystore
import javax.inject.Inject

/** The key that encrypts the app's keysets. It never leaves secure hardware. */
interface MasterKey {
    /** The master key, created on first use. Any failure throws: there is no unencrypted fallback. */
    fun aead(): Aead

    /** Deletes the master key, if it exists. */
    fun delete()
}

/**
 * [MasterKey] in the Android Keystore. Only these few calls need a real device; they are
 * covered by `KeystoreCryptoKeysTest` in androidTest.
 */
class AndroidKeystoreMasterKey @Inject constructor() : MasterKey {

    override fun aead(): Aead {
        if (!AndroidKeystore.hasKey(ALIAS)) AndroidKeystore.generateNewAes256GcmKey(ALIAS)
        return AndroidKeystore.getAead(ALIAS)
    }

    override fun delete() {
        if (AndroidKeystore.hasKey(ALIAS)) AndroidKeystore.deleteKey(ALIAS)
    }

    internal companion object {
        const val ALIAS = "prova_master_key"
    }
}
