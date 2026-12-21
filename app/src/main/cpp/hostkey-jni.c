#include <jni.h>
#include <stdint.h>
#include <string.h>
#include "includes.h"
#include "curve25519.h"
#include "dbrandom.h"

static void put_be32(unsigned char *out, uint32_t value) {
    out[0] = (unsigned char) (value >> 24);
    out[1] = (unsigned char) (value >> 16);
    out[2] = (unsigned char) (value >> 8);
    out[3] = (unsigned char) value;
}

JNIEXPORT jbyteArray JNICALL
Java_name_krot_adbsshtunnel_HostKeyGenerator_generate(JNIEnv *env, jclass type) {
    unsigned char secret[32];
    unsigned char public_key[32];
    unsigned char blob[83];
    static const char algorithm[] = "ssh-ed25519";
    jbyteArray result;
    (void) type;

    seedrandom();
    dropbear_ed25519_make_key(public_key, secret);
    put_be32(blob, (uint32_t) (sizeof(algorithm) - 1));
    memcpy(blob + 4, algorithm, sizeof(algorithm) - 1);
    put_be32(blob + 15, 64);
    memcpy(blob + 19, secret, 32);
    memcpy(blob + 51, public_key, 32);

    result = (*env)->NewByteArray(env, (jsize) sizeof(blob));
    if (result != NULL)
        (*env)->SetByteArrayRegion(env, result, 0, (jsize) sizeof(blob), (const jbyte *) blob);

    memset(blob, 0, sizeof(blob));
    memset(secret, 0, sizeof(secret));
    memset(public_key, 0, sizeof(public_key));
    return result;
}
