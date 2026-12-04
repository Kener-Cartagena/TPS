package io.github.kenercartagena.tps.transactions.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Assume;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.WithNull;

/**
 * The fingerprint that decides whether a retry with the same idempotency key is the same
 * request ({@link RequestFingerprint}): the same parts always give the same fingerprint,
 * and different parts never do, even when their texts run together ({@code "ab", "c"}
 * versus {@code "a", "bc"}) or a part is missing ({@code null}).
 */
class RequestFingerprintPropertyTests {

    @Property
    void theSamePartsAlwaysGiveTheSameFingerprint(
            @ForAll @Size(max = 6) List<@WithNull(0.2) String> parts) {
        RequestFingerprint first = RequestFingerprint.of(parts.toArray());
        // Equal parts, but other String objects: only their text counts.
        RequestFingerprint second = RequestFingerprint.of(parts.stream()
                .map(part -> part == null ? null : new String(part)).toArray());

        assertThat(second).isEqualTo(first);
        assertThat(first.value()).matches("[0-9a-f]{64}");
    }

    @Property
    void differentPartsGiveDifferentFingerprints(
            @ForAll @Size(max = 6) List<@WithNull(0.2) String> parts,
            @ForAll @Size(max = 6) List<@WithNull(0.2) String> otherParts) {
        Assume.that(!parts.equals(otherParts));

        assertThat(RequestFingerprint.of(otherParts.toArray()))
                .isNotEqualTo(RequestFingerprint.of(parts.toArray()));
    }

    /** Moving text from one part to the next is a different request. */
    @Property
    void movingTextBetweenPartsChangesTheFingerprint(@ForAll String text, @ForAll String other) {
        Assume.that(!text.isEmpty());
        String head = text.substring(0, text.length() - 1);
        String moved = text.substring(text.length() - 1);

        assertThat(RequestFingerprint.of(head, moved + other))
                .isNotEqualTo(RequestFingerprint.of(text, other));
    }

    /** A missing part is not the same as an empty one, nor as the text "-". */
    @Property
    void aMissingPartIsNeitherEmptyNorADash(@ForAll String before) {
        RequestFingerprint missing = RequestFingerprint.of(before, null);

        assertThat(RequestFingerprint.of(before, "")).isNotEqualTo(missing);
        assertThat(RequestFingerprint.of(before, "-")).isNotEqualTo(missing);
    }
}
