package com.eonmux.cadetcoder.build;

/**
 * Where the update check asks what the latest release of this build's origin repository is.
 *
 * <p>The port between the check and the network. The program asks the GitHub API
 * ({@link #origin()}); a test answers with the release it is about, so that what the check
 * concludes and prints can be shown without reaching GitHub or depending on what it publishes
 * that day.</p>
 *
 * <p>Implementations are thread-safe.</p>
 */
public interface ReleaseSource {

    /**
     * Asks for the latest release.
     *
     * @return what the source answered; never {@code null}, and every way of reaching nothing is
     *         an answer without a release rather than an exception
     */
    Answer latest();

    /**
     * The latest release of the repository stamped into this build, asked of the GitHub API.
     *
     * @return the source
     */
    static ReleaseSource origin() {
        return new ReleaseLookup();
    }

    /**
     * What a lookup came back with.
     *
     * @param release the latest release, or {@code null} when none was reached
     * @param refusal why the API refused the lookup, in words for the user, or {@code null} when it
     *                did not refuse -- a refusal has a remedy of its own, which "nothing reached"
     *                does not
     */
    record Answer(Release release, String refusal) {

        /**
         * @param release the release reached
         * @return an answer carrying it
         */
        public static Answer of(Release release) {
            return new Answer(release, null);
        }

        /** @return an answer that reached no release, for no reason the API stated */
        public static Answer none() {
            return new Answer(null, null);
        }
    }
}
