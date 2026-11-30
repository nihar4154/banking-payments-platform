package com.nihar.banking.customer.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

public final class Fingerprints {
  private Fingerprints() {}

  public static String customerCreate(
      String firstName, String lastName, String email, String phone, String address) {
    List<String> fields =
        List.of(
            normalize(firstName),
            normalize(lastName),
            normalize(email),
            phone == null ? "" : phone.trim(),
            normalize(address));
    // Retain stored digests when the separator is absent from every field.
    if (fields.stream().noneMatch(field -> field.contains("|"))) {
      return sha256(String.join("|", fields));
    }
    StringBuilder framed = new StringBuilder();
    for (String field : fields) {
      framed.append(field.length()).append(':').append(field);
    }
    return "v2:" + sha256(framed.toString());
  }

  private static String normalize(String value) {
    return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
  }

  private static String sha256(String s) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is unavailable", e);
    }
  }
}
