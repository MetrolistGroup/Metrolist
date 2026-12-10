# OpenScreen Cast authentication material

Copyright 2019 The Chromium Authors. Distributed under the accompanying [BSD-3-Clause license](LICENSE).

The Cast trust certificates and public test fixtures come from [OpenScreen revision 1da31f4a548b128d88695a8fe30e2db31eddcaf2](https://chromium.googlesource.com/openscreen/+/1da31f4a548b128d88695a8fe30e2db31eddcaf2/). The implementation follows its protocol definitions and authentication checks and uses Apple's Security framework for certificate paths and signatures.

Production roots are the unchanged DER arrays from `cast/common/certificate/` at that revision.

| Source file | DER bytes | DER SHA-256 |
| --- | ---: | --- |
| `cast_root_ca_cert_der-inc.h` | 969 | `809af14700b3fe2611ad597eb1584d6354313b64ccdb3390f097fa3e5826d6ca` |
| `eureka_root_ca_der-inc.h` | 967 | `caf6d1e37b532203e01a76bf07187bb731ccd38801565ab2211a2c0ab7f3bc46` |
| `cast_crl_root_ca_cert_der-inc.h` | 978 | `8b77c60291f9d62764613083f49750b1c5caac2d9efbe5a28edf301f9d84831d` |

The iOS crypto fixtures retain certificate blocks from `test/data/cast/common/certificate/certificates/chromecast_gen1.pem`, `test_tls_cert.pem`, `cast_test_root_ca.pem` and `cast_crl_test_root_ca.pem`. Message and signature blocks come from `test/data/cast/common/certificate/signeddata/2ZZBG9_FA8FCA3EF91A.pem`. The reduced revocation corpus retains records 6, 16, 20, 23 and 19 from `test/data/cast/common/certificate/testsuite/testsuite1.pb`, without changing their serialized contents. These test roots are absent from production authentication's trust store.

Protocol field numbers and defaults come from `cast/common/channel/proto/cast_channel.proto` and `cast/common/certificate/proto/revocation.proto`. Authentication ordering, signature input and digest behavior come from `cast/sender/channel/sender_socket_factory.cc`, `message_util.cc` and `cast_auth_util.cc`. Certificate dates, constraints and revocation follow `cast/common/certificate/cast_cert_validator.cc`, `boringssl_trust_store.cc`, `boringssl_parsed_certificate.cc` and `cast_crl.cc`. Metrolist requires the sender nonce to match; the inspected upstream context defaults to not enforcing that match.
