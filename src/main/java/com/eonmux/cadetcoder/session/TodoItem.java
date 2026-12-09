package com.eonmux.cadetcoder.session;

/**
 * One to-do in the session's list.
 *
 * <p>Immutable: all fields are final and there are no setters. A status transition rebuilds a
 * new instance through {@link #withStatus}, so shared in-memory state is never mutated in
 * place. Jackson rebuilds instances through the {@code @JsonCreator} constructor during session
 * deserialization.</p>
 */
public final class TodoItem {
    private final String   id;
    private final String   content;
    private final Status   status;
    private final Priority priority;

    /**
     * @param id       the to-do's identifier, unique within the session
     * @param content  what is to be done
     * @param status   how far it has got
     * @param priority how much it matters
     */
    @com.fasterxml.jackson.annotation.JsonCreator
    public TodoItem(
            @com.fasterxml.jackson.annotation.JsonProperty ("id") String id,
            @com.fasterxml.jackson.annotation.JsonProperty ("content") String content,
            @com.fasterxml.jackson.annotation.JsonProperty ("status") Status status,
            @com.fasterxml.jackson.annotation.JsonProperty ("priority") Priority priority) {
        this.id       = id;
        this.content  = content;
        this.status   = status;
        this.priority = priority;
    }

    /** @return the to-do's identifier */
    public String getId() {
        return id;
    }

    /** @return what is to be done */
    public String getContent() {
        return content;
    }

    /** @return how far the to-do has got */
    public Status getStatus() {
        return status;
    }

    /** @return how much the to-do matters */
    public Priority getPriority() {
        return priority;
    }

    /**
     * @param newStatus the status the copy has
     * @return a copy of this to-do with the given status; this instance is left untouched
     */
    public TodoItem withStatus(Status newStatus) {
        return new TodoItem(this.id, this.content, newStatus, this.priority);
    }

    /** How far a to-do has got. */
    public enum Status {
        PENDING, IN_PROGRESS, COMPLETED;

        /**
         * The status a text names.
         *
         * <p>Read in any case, with a hyphen or a space in place of the underscore, and with
         * {@code done} and {@code complete} for {@link #COMPLETED}: a model wrote {@code done},
         * and each of these forms names one status only.</p>
         *
         * @param text the status as written
         * @return the status
         * @throws IllegalArgumentException when the text names none
         */
        public static Status named(String text) {
            String name = text == null ? "" : text.strip().toUpperCase(java.util.Locale.ROOT)
                                                  .replace('-', '_').replace(' ', '_');
            if (name.equals("DONE") || name.equals("COMPLETE")) {
                return COMPLETED;
            }
            return valueOf(name);
        }
    }

    /** How much a to-do matters. */
    public enum Priority {
        HIGH, MEDIUM, LOW
    }
}
