package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.resume.ResumeBriefing;
import com.eonmux.cadetcoder.resume.ResumeTranscript;
import com.eonmux.cadetcoder.session.ResumePoint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * An interrupted chat being carried on: what it had done, and what the new run is told about it.
 *
 * <h2>Why the briefing is not carried into the next resume</h2>
 *
 * <p>A resumed run's transcript holds what it was told about the interrupt it carries on: which jobs
 * still ran, and the ids its timers were set again under. That is out of date at the next resume,
 * which tells its own, so only the line saying the run was resumed is kept.</p>
 *
 * <p>Immutable, so thread-safe.</p>
 *
 * @param chat     what the interrupted chat had done
 * @param briefing what the run is told about the interrupt, beyond its own record; never null
 */
record ChatResumption(ResumePoint.Chat chat, String briefing) {

    /** Tells a resumed run that it carries on an earlier one. */
    static final String RESUMED_NOTE =
            "The user interrupted an earlier run at this request, and has now resumed it. "
            + ResumeBriefing.STOPPED_IS_NOT_REFUSED;

    ChatResumption {
        briefing = briefing == null ? "" : briefing;
    }

    /** @return the transcript the run starts from: the earlier run's, then the interruption */
    List<String> priorTranscript() {
        List<String> prior = new ArrayList<>(chat.transcript());
        prior.add(interruptionEntry());
        return prior;
    }

    /** @return the transcript entry that tells the run it was interrupted, and what it left running */
    String interruptionEntry() {
        String note = briefing.isBlank() ? RESUMED_NOTE : RESUMED_NOTE + "\n" + briefing.strip();
        return "System: " + note;
    }

    /**
     * What a chat had done when it stopped.
     *
     * @param resumed the resumption the run carried on, or {@code null} for a new run
     * @param context the context its run ended with
     * @param args    its arguments
     * @param log     where a context value of the wrong type is reported
     * @return its request, the run's own conversation, and uber mode's count of passed questions
     */
    static ResumePoint.Chat progress(ChatResumption resumed, Map<String, Object> context,
                                     String[] args, LoggingCommandSupport log) {
        ChatContext chat    = ChatContext.fromMap(context, log);
        String      request = chat.getUserRequest() != null
                              ? chat.getUserRequest()
                              : String.join(" ", args == null ? new String[0] : args);
        String       told       = resumed == null ? null : resumed.interruptionEntry();
        List<String> transcript = new ArrayList<>();
        for (String entry : IterativeExecutor.ownTranscript(context)) {
            transcript.add(entry.equals(told) ? "System: " + RESUMED_NOTE : entry);
        }
        return new ResumePoint.Chat(request, ResumeTranscript.bounded(transcript),
                                    chat.getUberChecksPassed());
    }
}
