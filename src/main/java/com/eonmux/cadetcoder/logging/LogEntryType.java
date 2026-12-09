package com.eonmux.cadetcoder.logging;

import com.eonmux.cadetcoder.logging.SessionLogLine.Detail;
import com.eonmux.cadetcoder.logging.SessionLogLine.Head;
import com.eonmux.cadetcoder.logging.SessionLogLine.Shape;

/**
 * What a session log entry records, and how each kind reads in the readable log.
 *
 * <p>Each kind names its own shape, so a kind added without one does not compile; see
 * {@link SessionLogLine} for why that matters.</p>
 */
enum LogEntryType {
    USER_INPUT(new Shape("USER_INPUT", Head.MESSAGE)),
    COMMAND_START(new Shape("COMMAND_START", Head.MESSAGE,
                            new Detail("args", "Args"))),
    COMMAND_OUTPUT(new Shape("OUTPUT", Head.SHORTENED_MESSAGE)),
    COMMAND_END(new Shape("COMMAND_END", Head.MESSAGE,
                          new Detail("exitCode", "Exit Code"),
                          new Detail("duration", "Duration", "ms"))),
    AI_REQUEST(new Shape("AI_REQUEST", Head.SOURCE,
                         new Detail("model", "Model"),
                         new Detail("promptLength", "Prompt Length"))),
    AI_RESPONSE(new Shape("AI_RESPONSE", Head.SOURCE,
                          new Detail("responseLength", "Response Length"),
                          new Detail("duration", "Duration", "ms"))),
    LLM_REQUEST(new Shape("LLM_REQUEST", Head.MESSAGE,
                          new Detail("model", "Model"),
                          new Detail("payloadSize", "Payload Size", " bytes"))),
    LLM_RESPONSE(new Shape("LLM_RESPONSE", Head.MESSAGE,
                           new Detail("model", "Model"),
                           new Detail("duration", "Duration", "ms"),
                           new Detail("responseSize", "Response Size", " bytes"))),
    FILE_OPERATION(new Shape("FILE_OP", Head.MESSAGE,
                             new Detail("path", "Path"),
                             new Detail("success", "Success"))),
    ERROR(new Shape("ERROR", Head.MESSAGE)),
    SESSION_EVENT(new Shape("SESSION", Head.MESSAGE)),
    SECURITY_EVENT(new Shape("SECURITY", Head.MESSAGE,
                             new Detail("allowed", "Allowed"),
                             new Detail("outcome", "Outcome"))),
    PERFORMANCE(new Shape("PERFORMANCE", Head.MESSAGE,
                          new Detail("duration", "Duration", "ms")));

    private final Shape readableShape;

    LogEntryType(Shape readableShape) {
        this.readableShape = readableShape;
    }

    /** @return how an entry of this kind is written in the readable log */
    Shape readableShape() {
        return readableShape;
    }
}
