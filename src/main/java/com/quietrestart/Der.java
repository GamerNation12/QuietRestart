package com.quietrestart;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.util.Arrays;

/** Writes the one thing Java can't by itself: the request for a certificate. */
final class Der {
    private static final byte[] EXTENSIONS = {0x06, 9, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 1, 9, 14};
    private static final byte[] OTHER_NAMES = {0x06, 3, 0x55, 0x1d, 17};
    private static final byte[] ECDSA_SHA256 = {0x06, 8, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 4, 3, 2};

    private Der() {}

    /** A PKCS #10 request for one name, signed with its P-256 key. */
    static byte[] request(KeyPair key, String name) throws GeneralSecurityException {
        byte[] text = name.getBytes(StandardCharsets.US_ASCII);
        byte[] names = part(0x30, part(0x82, text));
        byte[] extensions = part(0x30, part(0x30, OTHER_NAMES, part(0x04, names)));
        byte[] info = part(0x30,
                part(0x02, new byte[]{0}),
                part(0x30), // the name is in the extension
                key.getPublic().getEncoded(),
                part(0xa0, part(0x30, EXTENSIONS, part(0x31, extensions))));
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(key.getPrivate());
        s.update(info);
        return part(0x30, info, part(0x30, ECDSA_SHA256), part(0x03, new byte[]{0}, s.sign()));
    }

    private static byte[] part(int tag, byte[]... contents) {
        int length = Arrays.stream(contents).mapToInt(c -> c.length).sum();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        if (length > 255) {
            out.write(0x82);
            out.write(length >> 8);
        } else if (length > 127) out.write(0x81);
        out.write(length);
        for (byte[] c : contents) out.writeBytes(c);
        return out.toByteArray();
    }
}
