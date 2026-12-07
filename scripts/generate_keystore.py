#!/usr/bin/env python3
"""
Генерация ключа подписи для релизных APK.

Ключ используется CI для подписи релизных сборок. Постоянный ключ обязателен
для работы OTA-обновлений: Android откажется устанавливать обновление,
подписанное другим ключом, поверх уже установленной версии.

Формат: PKCS12 (поддерживается Android Gradle Plugin и apksigner).

Запуск:
    python3 scripts/generate_keystore.py --out keystore/release.keystore \
        --storepass mobilepermission --keypass mobilepermission --alias mobilepermission
"""
import argparse
import datetime
import os
import sys

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID
from cryptography.hazmat.primitives.serialization import pkcs12


def main() -> int:
    parser = argparse.ArgumentParser(description="Генерация keystore для подписи APK")
    parser.add_argument("--out", default="keystore/release.keystore")
    parser.add_argument("--storepass", default="mobilepermission")
    parser.add_argument("--keypass", default="mobilepermission")
    parser.add_argument("--alias", default="mobilepermission")
    parser.add_argument("--validity-days", type=int, default=10950)  # 30 лет
    args = parser.parse_args()

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)

    key = rsa.generate_private_key(public_exponent=65537, key_size=4096)

    subject = issuer = x509.Name([
        x509.NameAttribute(NameOID.COUNTRY_NAME, "RU"),
        x509.NameAttribute(NameOID.ORGANIZATION_NAME, "MOBILE Permission"),
        x509.NameAttribute(NameOID.ORGANIZATIONAL_UNIT_NAME, "Release"),
        x509.NameAttribute(NameOID.COMMON_NAME, "MOBILE Permission Release"),
    ])

    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (
        x509.CertificateBuilder()
        .subject_name(subject)
        .issuer_name(issuer)
        .public_key(key.public_key())
        .serial_number(x509.random_serial_number())
        .not_valid_before(now - datetime.timedelta(days=1))
        .not_valid_after(now + datetime.timedelta(days=args.validity_days))
        .add_extension(x509.BasicConstraints(ca=True, path_length=None), critical=True)
        .add_extension(
            x509.KeyUsage(
                digital_signature=True,
                content_commitment=False,
                key_encipherment=False,
                data_encipherment=False,
                key_agreement=False,
                key_cert_sign=True,
                crl_sign=True,
                encipher_only=False,
                decipher_only=False,
            ),
            critical=True,
        )
        .sign(key, hashes.SHA256())
    )

    p12 = pkcs12.serialize_key_and_certificates(
        name=args.alias.encode("utf-8"),
        key=key,
        cert=cert,
        cas=None,
        encryption_algorithm=serialization.BestAvailableEncryption(
            args.storepass.encode("utf-8")
        ),
    )

    with open(args.out, "wb") as fh:
        fh.write(p12)

    os.chmod(args.out, 0o600)
    fingerprint = cert.fingerprint(hashes.SHA256()).hex()
    print(f"✅ Keystore создан: {args.out}")
    print(f"   alias:   {args.alias}")
    print(f"   пароль:  {args.storepass}")
    print(f"   SHA-256: {fingerprint}")
    print(f"   срок:    до {cert.not_valid_after_utc.date()}")
    print("   Проверка: keytool -list -v -keystore <файл> -storepass <пароль> -alias <alias>")
    return 0


if __name__ == "__main__":
    sys.exit(main())
