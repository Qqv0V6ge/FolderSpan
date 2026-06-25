#include <openssl/bio.h>
#include <openssl/bn.h>
#include <openssl/buffer.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/pem.h>
#include <openssl/rsa.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>
#include <stdlib.h>
#include <string.h>

static inline void fm_openssl_init(void) {
    OPENSSL_init_ssl(0, NULL);
}

static inline EVP_PKEY *fm_generate_rsa_key(void) {
    EVP_PKEY *pkey = EVP_PKEY_new();
    RSA *rsa = RSA_new();
    BIGNUM *bn = BN_new();
    if (pkey == NULL || rsa == NULL || bn == NULL) {
        EVP_PKEY_free(pkey);
        RSA_free(rsa);
        BN_free(bn);
        return NULL;
    }
    if (BN_set_word(bn, RSA_F4) != 1 || RSA_generate_key_ex(rsa, 2048, bn, NULL) != 1) {
        EVP_PKEY_free(pkey);
        RSA_free(rsa);
        BN_free(bn);
        return NULL;
    }
    if (EVP_PKEY_assign_RSA(pkey, rsa) != 1) {
        EVP_PKEY_free(pkey);
        RSA_free(rsa);
        BN_free(bn);
        return NULL;
    }
    BN_free(bn);
    return pkey;
}

static inline X509 *fm_generate_self_signed_cert(EVP_PKEY *pkey) {
    X509 *cert = X509_new();
    if (cert == NULL) return NULL;
    ASN1_INTEGER_set(X509_get_serialNumber(cert), 1);
    X509_gmtime_adj(X509_get_notBefore(cert), -24L * 60L * 60L);
    X509_gmtime_adj(X509_get_notAfter(cert), 20L * 365L * 24L * 60L * 60L);
    X509_set_pubkey(cert, pkey);

    X509_NAME *name = X509_get_subject_name(cert);
    X509_NAME_add_entry_by_txt(
        name,
        "CN",
        MBSTRING_ASC,
        (const unsigned char *)"FileManager Device",
        -1,
        -1,
        0
    );
    X509_set_issuer_name(cert, name);

    if (X509_sign(cert, pkey, EVP_sha256()) == 0) {
        X509_free(cert);
        return NULL;
    }
    return cert;
}

static inline char *fm_x509_to_pem(X509 *cert) {
    BIO *bio = BIO_new(BIO_s_mem());
    if (bio == NULL) return NULL;
    if (PEM_write_bio_X509(bio, cert) != 1) {
        BIO_free(bio);
        return NULL;
    }
    BUF_MEM *mem = NULL;
    BIO_get_mem_ptr(bio, &mem);
    if (mem == NULL) {
        BIO_free(bio);
        return NULL;
    }
    char *out = (char *)malloc(mem->length + 1);
    if (out == NULL) {
        BIO_free(bio);
        return NULL;
    }
    memcpy(out, mem->data, mem->length);
    out[mem->length] = '\0';
    BIO_free(bio);
    return out;
}

static inline char *fm_private_key_to_pem(EVP_PKEY *pkey) {
    BIO *bio = BIO_new(BIO_s_mem());
    if (bio == NULL) return NULL;
    if (PEM_write_bio_PrivateKey(bio, pkey, NULL, NULL, 0, NULL, NULL) != 1) {
        BIO_free(bio);
        return NULL;
    }
    BUF_MEM *mem = NULL;
    BIO_get_mem_ptr(bio, &mem);
    if (mem == NULL) {
        BIO_free(bio);
        return NULL;
    }
    char *out = (char *)malloc(mem->length + 1);
    if (out == NULL) {
        BIO_free(bio);
        return NULL;
    }
    memcpy(out, mem->data, mem->length);
    out[mem->length] = '\0';
    BIO_free(bio);
    return out;
}

static inline X509 *fm_read_x509_pem(const char *pem) {
    BIO *bio = BIO_new_mem_buf(pem, -1);
    if (bio == NULL) return NULL;
    X509 *cert = PEM_read_bio_X509(bio, NULL, NULL, NULL);
    BIO_free(bio);
    return cert;
}

static inline EVP_PKEY *fm_read_private_key_pem(const char *pem) {
    BIO *bio = BIO_new_mem_buf(pem, -1);
    if (bio == NULL) return NULL;
    EVP_PKEY *pkey = PEM_read_bio_PrivateKey(bio, NULL, NULL, NULL);
    BIO_free(bio);
    return pkey;
}

static inline int fm_x509_sha256_fingerprint(X509 *cert, unsigned char *out, unsigned int *out_len) {
    return X509_digest(cert, EVP_sha256(), out, out_len);
}

static inline SSL_CTX *fm_create_server_ctx(const char *cert_pem, const char *key_pem) {
    fm_openssl_init();
    SSL_CTX *ctx = SSL_CTX_new(TLS_server_method());
    if (ctx == NULL) return NULL;

    X509 *cert = fm_read_x509_pem(cert_pem);
    EVP_PKEY *pkey = fm_read_private_key_pem(key_pem);
    if (cert == NULL || pkey == NULL) {
        X509_free(cert);
        EVP_PKEY_free(pkey);
        SSL_CTX_free(ctx);
        return NULL;
    }

    SSL_CTX_set_min_proto_version(ctx, TLS1_2_VERSION);
    int ok = SSL_CTX_use_certificate(ctx, cert) == 1 &&
        SSL_CTX_use_PrivateKey(ctx, pkey) == 1 &&
        SSL_CTX_check_private_key(ctx) == 1;

    X509_free(cert);
    EVP_PKEY_free(pkey);
    if (!ok) {
        SSL_CTX_free(ctx);
        return NULL;
    }
    return ctx;
}
