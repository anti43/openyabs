/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.pruefung.util;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * RFC 9562 UUIDv7 generator (48-bit Unix epoch milliseconds + version 7 +
 * variant 2 + 74 bits of cryptographic randomness).
 */
public final class UuidV7 {

    private static final SecureRandom RNG = new SecureRandom();

    private UuidV7() {
    }

    public static UUID generate() {
        long ms = System.currentTimeMillis() & 0xFFFFFFFFFFFFL;
        byte[] rnd = new byte[10];
        RNG.nextBytes(rnd);

        long msb = (ms << 16)
                | (0x7000L)
                | ((rnd[0] & 0x0FL) << 8)
                | (rnd[1] & 0xFFL);

        long lsb = ((0x80L | (rnd[2] & 0x3FL)) << 56)
                | ((rnd[3] & 0xFFL) << 48)
                | ((rnd[4] & 0xFFL) << 40)
                | ((rnd[5] & 0xFFL) << 32)
                | ((rnd[6] & 0xFFL) << 24)
                | ((rnd[7] & 0xFFL) << 16)
                | ((rnd[8] & 0xFFL) << 8)
                | (rnd[9] & 0xFFL);

        return new UUID(msb, lsb);
    }

    public static String nextId() {
        return generate().toString();
    }
}
