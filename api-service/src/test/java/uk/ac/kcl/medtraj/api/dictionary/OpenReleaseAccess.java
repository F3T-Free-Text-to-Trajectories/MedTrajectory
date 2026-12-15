package uk.ac.kcl.medtraj.api.dictionary;

import java.io.IOException;
import java.io.OutputStream;

/** Test access to the package-private parts of {@link OpenRelease}. */
public final class OpenReleaseAccess {

    private OpenReleaseAccess() {
    }

    public static String sssom(ReleaseSnapshot snap, ReleaseSnapshot.CodeSystemInfo s) {
        return OpenRelease.sssom(snap, s);
    }

    public static void write(ReleaseSnapshot snap, OutputStream out) throws IOException {
        OpenRelease.write(snap, out);
    }
}
