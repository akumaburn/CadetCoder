package com.eonmux.cadetcoder.session;


import java.util.List;

/**
 * What a session is: what was said, what is left to do, and what was on screen.
 *
 * <h2>What is deliberately not here</h2>
 *
 * <p>Anything nothing both sets and reads, such as open files, cursor positions, the current
 * command or the last AI response. State that is persisted but never both written and read is
 * worse than absent: it reads as a feature, a reader of it reads a value that is empty by
 * construction, and the next person to touch it has to prove it does nothing before they can
 * change it.</p>
 *
 * <p>Sessions that carry such properties still load fine: the class is annotated to ignore
 * what it does not recognise, so the guarantee belongs to the type rather than to whichever mapper
 * happens to be reading it.</p>
 *
 * <h2>Why the collection getters never return {@code null}</h2>
 *
 * <p>A fresh session initialises its fields, but a session read back from JSON has whatever the
 * document contained, and every absent field would stay {@code null}. That is not a hypothetical:
 * a document written before a field existed, or by a build that has since dropped it, loads with
 * the field unset — and the first thing the next turn does is
 * {@code getConversationHistory().isEmpty()}, which throws. Losing a session to a
 * {@code NullPointerException} on the turn AFTER it was restored is the worst available outcome,
 * because the failure looks like a bug in the conversation rather than in the file.</p>
 *
 * <p>Not thread-safe: the live session is only touched under {@link SessionStore}'s monitor, and
 * what it hands out is a copy.</p>
 */
@com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
public final class SessionState {
    private String                         sessionId;
    private long                           createdAt;
    private long                           lastModified;
    private List<String>                   conversationHistory;
    private List<TodoItem> todoList;

    /**
     * The shell's scrollback as it stood when the session was saved.
     *
     * <p>Kept apart from {@link #conversationHistory}, which is the MODEL's memory: that list has to
     * stay clean and token-bounded, and using it for the display meant a reopened session showed the
     * conversation with every command and its output removed from the middle.</p>
     */
    private List<TranscriptEntry>          transcript;

    /** Where the last interrupted run stopped, or {@code null} when there is nothing to resume. */
    private ResumePoint                    resumePoint;

    /**
     * The directory the session was started in, absolute and normalized, or {@code null} for a
     * session written before this was recorded.
     *
     * <p>A session belongs to the directory it was started in for its whole life, and the property
     * is never refreshed: {@link SessionStore} continues a session only in that directory, and
     * starts a new one anywhere else. The same rule {@link ResumePoint#isHere()} applies to an
     * interrupted run, and the same method names it here.</p>
     */
    private String                         project;

    public SessionState() {
    }

    /** @return the saved scrollback; never {@code null} */
    public List<TranscriptEntry> getTranscript() {
        if (transcript == null) {
            transcript = new java.util.ArrayList<>();
        }
        return transcript;
    }

    public void setTranscript(List<TranscriptEntry> transcript) {
        this.transcript = transcript;
    }

    /** @return the conversation, oldest first; never {@code null} */
    public List<String> getConversationHistory() {
        if (conversationHistory == null) {
            conversationHistory = new java.util.ArrayList<>();
        }
        return conversationHistory;
    }

    public void setConversationHistory(List<String> conversationHistory) {
        this.conversationHistory = conversationHistory;
    }

    public List<TodoItem> getTodoList() {
        if (todoList == null) {
            todoList = new java.util.ArrayList<>();
        }
        return todoList;
    }

    public void setTodoList(List<TodoItem> todoList) {
        this.todoList = todoList;
    }

    /** @return where the last interrupted run stopped, or {@code null} */
    public ResumePoint getResumePoint() {
        return resumePoint;
    }

    public void setResumePoint(ResumePoint resumePoint) {
        this.resumePoint = resumePoint;
    }

    /** @return the directory the session was started in, or {@code null} when it records none */
    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    /**
     * @return whether the session was started in the directory this process works in. A session
     *         that records no directory was written by a build that kept none, and cannot establish
     *         that it belongs here, so it answers {@code false}.
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isHere() {
        return project != null && !project.isBlank()
               && ResumePoint.projectHere().equals(
                       java.nio.file.Paths.get(project).toAbsolutePath().normalize().toString());
    }

    /**
     * @return whether the session holds nothing a later run could use: no conversation, no todo
     *         list, no scrollback and no resume point
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean holdsNothing() {
        return getConversationHistory().isEmpty() && getTodoList().isEmpty()
               && getTranscript().isEmpty() && resumePoint == null;
    }

    public String getSessionId() {
        if (sessionId == null) {
            sessionId = java.util.UUID.randomUUID().toString();
        }
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getLastModified() {
        return lastModified;
    }

    public void setLastModified(long lastModified) {
        this.lastModified = lastModified;
    }
}
