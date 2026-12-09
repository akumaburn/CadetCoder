# Project context for CadetCoder

CadetCoder reads `CADET.md` from the working directory and puts it into the AI
system prompt. See `context/ProjectContext.java`. This file is therefore what
the assistant knows about the repository when you point CadetCoder at itself.
Manage it with `context show`, `context create`, `context reload` and
`context clear`.

## Project overview

CadetCoder is a Java 17 command-line coding assistant. It exposes file, search,
git, web and notebook commands directly. It also runs an agentic `chat` and
`agent` loop that drives those same commands from a request in plain English.

Model access goes through 27 provider connectors backed by the models.dev
catalog, or through a local OpenAI-compatible endpoint. A connector the catalog
does not carry is asked for its own model list at `{base}/models`. A gateway
whose models do not all answer on one wire protocol chooses per model through
`ModelWire`.

Build with Maven. The entry point is `com.eonmux.cadetcoder.Main`. The artifact
is `target/CadetCoder-1.6.1-SNAPSHOT.jar`.

## Architecture

### The composition root

`Main` is the composition root. It parses the global options
(`GlobalOptions`, `ProviderOptions`, `SessionOptions`), and
`Main.overrideConfiguration` then opens the configuration the command line
names, applies the options to it, and builds one `Services` and one
`CommandFactory` over the result. Everything the invocation runs is
constructed from those two, once, before any command runs.

`Services` builds each application service once per invocation: the
configuration (`ConfigStore`), the safety policy (`security/Safeguards`), the
permission modes, the `FailureReporter`, the timers, jobs and workers
(`jobs/BackgroundWork`), the session, and the services that talk to the model.
Only the wiring code in the root package reads it, such as `Main`,
`InvocationRun` and `CommandFactory`. No class outside it receives `Services`
or reaches a service through it.

The session, `CADET.md`, the repository and the model's services are built the
first time something asks for them (`OnFirstUse`), and so is the search index
(`ContextEngineSource.onFirstUse`). Building them is visible: opening the
session reads and may rewrite `session.json`, and reading `CADET.md` or opening
the repository prints what was found. A run such as `--version` or `ls`
therefore touches none of them.

What a run reads from outside the process arrives as `Surroundings`: the
`Clock`, the `util/Ticker` that measures elapsed time, the `build/ReleaseSource`
the update check asks, and the `commands/WebSearchSource` that `websearch`
asks. `Surroundings.ofThisMachine()` is the machine's own.
`Main.execute(args, surroundings)` runs the whole program against others, which
is how a test runs it without the network.

### One dispatch path

`CommandFactory` constructs every command, each with the services it needs
through its constructor. A command it does not construct does not exist.
`newRegistry()` makes a `CommandRegistry` and registers a new instance of every
command in it, under the name its `@Command(name=...)` declares; two commands
that declare one name throw `IllegalStateException`. Each registry holds
instances of its own, because a command keeps the state of the run it is in. The
command line, a script, the interactive shell and each worker get a registry of
their own. A command that dispatches others, such as `bash`, `plan` or `help`,
is given the registry it is in.

`CommandRegistry` invokes `execute(String[])`. An unknown command asked for by a
model is answered with the list of commands it may run.

The command line, the interactive shell and the agentic loops all go through a
registry, so a command behaves the same on every surface. `Main` declares no
picocli subcommands; see the comment on its `@Command` annotation.

`CommandCatalog` is the single source of truth for the command list injected
into the LLM system prompt. `ChatCommand`, `AgentPrompts` (the classic agent
loop) and the harness's `CommandEnvironment` share it, so the advertised tools
cannot drift per entry point.

`InputRouter` makes one decision for every entry point. A leading `/` means
"command"; anything else is a message for the AI, and `//` escapes. About twenty
command names are also ordinary English words, so a decision made from the bare
first word executes plain sentences as tool calls. The command line keeps bare
dispatch, so `cadet ls src` runs `ls`. The interactive shell requires the slash.

`CommandLineTokenizer` is the one quote-aware tokenizer behind the shell, both
script runners and the ARGS of every action. It follows the shell's backslash
rules for quotes, backslashes and whitespace. It keeps a backslash before any
other character, because search patterns and paths use it. No other parser of
quotes exists, so the escaped quotes in `"case \"kernel\""` reach the command as
quotes.

### The agent harness

`harness/loop/Harness` implements the loop that `agent` runs under: observe,
deliberate, commit, observe. The harness appends what the agent saw, what it did
and what happened next to a hash-chained ledger.

The agent's beliefs about the project are an executable model. `certify` replays
the whole ledger through that model. It reports whether every transition held,
and which of the model's rules the ledger exercised.

`CommitGate` is the only channel to the world. The gate applies these rules:

- A plan needs a green certificate that covers the current ledger head.
- The gate cuts the plan off at the first step that turns on a rule nothing
  exercised.
- The gate measures the plan against a policy that belongs to the caller. The
  agent does not own that policy.

Each run gets `.cadet/runs/<stamp>-<unique>/`. The harness creates that
directory itself and does not compute its name in advance, so workers that start
inside the same second cannot collide. The record opens with what the run was
asked to do and closes with how it ended. `runs` reads one back long afterwards
without a write to it.

`agent -c <command>` makes the exit code of that command decide when the task is
done, in place of the agent's opinion. `agent` itself exits 0 only for a run
that finished. `--classic` selects the classic loop, which keeps no record. A
caller must ask for it by name, so no run downgrades into one quietly.

`Budget.plateau()` compares two snapshots four deliberations apart and reports
when neither certification nor mispredictions moved. An agent inside a loop
always has a reason for its next step, so the harness makes that judgement from
the record and does not ask the agent. The driver hands the session to the next
reasoner in the list, with the beliefs and the latest certificate in front of
it.

`Reasoners` builds that list from `ai.escalateTo`, with one entry when nothing
is named, so the hand-over never fires by accident. The run reports two
misconfigurations when it starts: a named model already in use, and a model on a
provider that is not configured. A plateau with nobody left to hand to reaches
the watch once.

### Loops and progress

#### Loop guards

`ActionLoopGuard` refuses repetition that cannot produce new information. It
compares the full action, which is the command and its normalized arguments, and
also the result that action produced. `ChatActionStep` and `ClassicAgentAction`
share it.
Detection that keys on command names alone blocks ordinary work, so CadetCoder
uses none of it. That covers three greps in a row, `read` and `grep`
alternation, and "similar" filenames.

There is no default iteration or step ceiling. A ceiling cuts off long tasks
that work and does nothing for a run stuck early. Two guards cover the two loop
shapes:

- `ActionLoopGuard` watches the actions that chat and the classic agent loop
  propose. It ends the run once several in a row are refused as non-productive.
- `IterationProgressGuard` watches the responses that `ConversationRun`
  receives. That is the only signal available for the ten commands that never
  propose an action.

Explicit budgets remain available through `agent -m/-t` and
`-Dcadet.iterative.maxIterations`.

Identical bytes in can legitimately mean identical bytes out, at temperature
zero or behind a provider cache. `IterationProgressGuard` therefore supplies a
nudge that carries a unique token, and `ModelTurn` appends it to the next
request before the guard stops a run. The request then differs from the one that
was answered deterministically, and the text says why the nudge is there.
`ModelTurn` appends it after the transcript is rendered and never records it
into the transcript, which keeps it compatible
with the append-only prompt rule. It sits past the shared prefix, so it costs
its own tokens and invalidates nothing.

#### Timers

`timers/` holds repeated check-ins that the model creates with the `timer`
command. An agent has no clock, so it gets one it can set. Every loop appends
the timers that are due to the prompt it is about to send, with the instruction,
the firing count and the time. Missed firings collapse into one: a run that
spent twenty minutes inside a command gets one reminder in place of ten. A
firing leaves the register as it is reported, so the count always means how many
times the thing happened.

`TimerScope` keeps the timers of concurrent agents apart. A note a worker left
itself must not arrive in a sibling's prompt. A named scope is discarded with
the work that opened it, because worker names repeat between runs. Like the
progress nudge, a firing is appended after the transcript is rendered and never
recorded into it.

#### Background jobs

`jobs/` holds work that the step which started it does not wait for. `bash`
waits, so a build longer than its timeout is killed before it ends and the step
is spent on the wait. `job start` runs the same command without the wait: the
call returns at once, `JobOutput` accumulates what the command prints, and the
ending reaches the model in a later prompt.

`JobOutput` is bounded and counts what it dropped. A reader handed a transcript
that begins in the middle concludes that the build printed no errors when the
errors scrolled off. A read carries a cursor and answers what is new, so a job
watched over ten steps does not spend the context window ten times on the same
lines.

`JobRegistry` takes an owner from `TimerScope.current()` and hands endings out
through take, delivered and return-undelivered, for the reason timers do. An
ending announced twice tells the model the build finished again several steps
after it did. An ending taken by a prompt that is never sent is never announced
at all.

`JobNotice` writes the `[job]` lines. It quotes the last twenty lines of a job
that failed, because a run told only that the build failed acts without a
reason. Eight jobs may run at once (`JobRegistry.MAX_RUNNING`), and an exit hook
stops what is left, so an exit leaves no processes behind the session.
`JobRegistry` keeps its jobs in the order they started, so every list of jobs
comes out in the same order on every run.

A `job wait` that runs out, and a `job output` with nothing new, both say how
long the job ran. The wait also says how many lines the job printed and quotes
the latest. `ActionLoopGuard` refuses a command repeated with the same result,
so each answer carries the job's progress. A repeated wait on a long job
therefore differs from the last one and is not refused as a loop.

Jobs run at the same time, and the model is told so, because a model that does
not know that starts independent jobs one after another. The loop allows one
action per step, so one `job start` action takes a command on each line.
`ai/parsing/JobStartLine.argvFor` turns such an action into `start-each`, which
screens and starts each line as a `job start` of its own. A line that is refused
or does not fit under the limit does not stop the others.
`JobCommand.startedCommands` gives every line to the screen in
`ActionShellScreen`, because a screen shown only the first line would let the
rest through unread.

`JobNotice.stillRunning` lists the scope's jobs that still run at the end of
every chat and agent prompt, with the number in use against the limit. It is
read and not taken. It is not written into the Cadet transcript, where it would
be stored again every round.

A run often needs only some of its jobs before it can go on, so `job wait` waits
for the jobs it names:

- It returns when the first of them ends, or with `--all` when every one ended.
- With no ids it waits for the caller's own jobs that still run.
- It skips a job whose ending was already announced
  (`JobRegistry.wasAnnounced`).

The model can therefore repeat the same wait after each ending, and each repeat
waits for the rest. Each answer names the jobs that ended, gives the progress of
the others, and quotes the wait that continues. A wait may last an hour, so a
forty-minute fit costs one wait. The catalog states the machine's cores and
memory, because a model that does not know the machine's size starts more work
than it can hold.

A run that says it is done while its jobs still run is sent back once for each
set of jobs that still run, whether or not uber mode is on. `JobsLeftRunning`
does this from `CompletionChallenge` and `AgentCompletionCheck.questioned`.
Nothing resumes a run after it ends, so the model chooses then. It waits for the
jobs whose results it needs, stops the ones it does not need, or says it is done
again and leaves them to run. The ids it was asked about are kept in the run's
context between steps.

`CommandGate` holds the screen and the confirmation that `bash` and `job start`
share. One copy means that a job, which runs unwatched for as long as it likes,
gets the same screen as `bash`. A job's command line is never split and
rejoined: `ActionArguments` passes it through as one argument, and
`ActionShellScreen` screens the command itself and skips the `start` in front of
it. Tokenized and
joined with single spaces, `grep -r "foo bar" .` becomes a different command,
which would run without complaint and be reported as the one asked for.

#### Uber mode and completion

With `ai.uberMode` on, CadetCoder tells the model what "finished" means here:
every part of the request, verified by a run of the project's own checks, with
the code around it still in agreement. It then sends a claim of completion back
to be checked against the request. It does not check the claim against the
summary, because the same understanding that decided the work was done wrote the
summary.

There are two closing questions, asked in turn. One is about the request the run
started from, and one is about what the run changed. A claim that answers a
question, with no work done since, moves to the next. A run that answers them
all in a row is believed and ends. Any action sets the count back to the first
question.

The questions are therefore unbounded over a run. A model that keeps finding
work is asked again each time, and the way out is to answer the questions. All
three loops honour it:

- chat through `CompletionChallenge`;
- the classic agent loop through a correction carried in its context;
- the harness through `harness/loop/RunSignals`.

`RunSignals` is an interface in `harness/loop`, and `harness/cadet/CadetSignals`
implements it. Only `harness/cadet` imports the rest of CadetCoder beyond
`util`, so the harness loop stays independent of the tool it runs inside. Uber
mode is deliberately absent from `CommandCatalog`.

#### `loop` and `loopfresh`

`loop` and `loopfresh` run one goal as a full chat run, a hundred times by
default and up to a thousand, with `--times=<n>`. Every pass runs: nothing stops
early because the model says the goal is met, which is the whole difference from
an ordinary run. Ctrl-C is the way out. Each pass is its own conversation, so no
transcript grows across them and `TranscriptCompactor` still bounds each one.
What carries between passes is the project itself.

`loop` also tells a pass the tail of what the last one said. `loopfresh`
withholds it, for a goal where the last attempt is a rut to avoid. Both are in
`ModelDispatch.STARTS_A_LOOP`, so a model inside a run cannot start one.
`OutputCapture.collectAlongside` lets a pass be recorded and watched at once.

A pass that FAILED still counts, because it did work and left it where the next
pass reads it. A pass that could not reach the model at all does not count, and
stops the loop. `IterativeExecutor` answers `ExitCode.UNREACHABLE` for a request
that never arrived, which tells the two apart. So a provider that cuts the
account off part way through a loop stops the loop. The passes left do not fail
in a few seconds and count as done.

A pass the user interrupted is not counted as done. The loop saves the pass it
was on and what the pass had done, and `resume` carries that pass on; see
[Resume points](#resume-points).

A pass the provider cut short after it did work is reported with its iterations
and is not counted among the passes left unrun. `LoopCommand.cutShort` says "did
no work" only of a pass that never reached the model.

`commands/LoopPass` names the iterations. Every pass is its own run that counts
its turns from one. Without the pass in the name, a long loop prints
`Iteration 1` again after `Iteration 31`, with no other sign that a pass ended.
`ModelTurn` asks `LoopPass.opening` what to call each turn. That gives
`Pass 2 of 100, iteration 3 (114 overall)` inside a loop and the bare
`Iteration 3` outside one.

One call opens a turn and names it, so a second site cannot take the name and
skip the count. The name is held per thread and deliberately not carried by
`ThreadHandover`: work handed to a thread of its own inside a pass is a run of
its own with turns of its own. The closing line reports the passes and the
iterations together.

### Prompts and caching

`IterativeExecutor.conversation` renders the whole transcript in order, so turn
N+1 is turn N plus the new exchange. Caching matches on a shared prefix, so
prompts must stay append-only. `ConversationRun`, the executor's run, owns the
transcript list and re-asserts ownership after every `context.putAll`, so no
step can swap in a shorter one. Nothing volatile may go anywhere but the end.
`PromptCachePrefixTest` pins the invariant.

A step that sends a turn of its own must render it with `RunTranscript.render`
and append it to the transcript. `chat` sends its
first turn from the `analyze_request` step. `ChatContext` carries the live
transcript for that, and the step appends the request entry and the model's
reply.
`EachChatTurnRepeatsTheTurnBeforeItTest` checks that every chat request starts
with the whole of the previous one.

Every loop's own system prompt opens with `CommandCatalog.promptBlock`, the
command list under `THE COMMANDS`, so the text after the principles is the same
in `chat`, the classic agent loop and the harness. A worker gets
`CommandCatalog.workerCommands()`, through `CommandCatalog.forThisAgent()`. The
harness takes the block from `Environment.reference()`, which `SystemPrompt`
renders first. `CommandEnvironment.describe()` ends with the task, and
`agent.md` ends with Task Context, so different runs share everything before
the task. The shipped `chat.md` and `agent.md` have no `{{available_commands}}`
slot. A custom template that still has one gets a sentence that points to the
list. `EveryLoopOpensWithTheSameCommandListTest` pins the order.

`ai/SystemPromptProvider` loads the `system` prompt template, and
`CompletionService.complete` puts it in front of whatever system prompt the caller
supplied. Every completion passes through that one point, so a command cannot
forget it, and the six commands that pass no system prompt still get it. The
principles lead and the command's contract follows, for two reasons:

- A model weights format instructions nearest the user turn most heavily.
- A constant prefix is what a provider can cache.

The template engine reports a load failure: it returns the failure message as
though it were the template. The provider recognises those and contributes
nothing, so no request starts with an error string.

`net/PromptCachePolicy` decides whether to mark a request with a cache
breakpoint:

- Anthropic and OpenRouter use `cache_control`.
- Bedrock uses `cachePoint`.
- OpenAI and Azure OpenAI get `prompt_cache_breakpoint` on GPT-5.6 and later
  families, at the end of the shared opening only. `OpenAiCacheBreakpoints`
  reads the family from the model id. Earlier models reject the field.
- The other OpenAI-compatible providers and Google get nothing, because they
  match a shared prefix automatically.

`ai/SharedOpening` finds where the opening that every loop shares ends: the
principles and `CommandCatalog.promptBlock`. A backend that marks a breakpoint
cuts the system prompt there into two marked parts. The point is found in the
text, so `PromptData` carries nothing extra, and a prompt without the opening
is marked as one part. `InlineCacheMarker` names the two ways a Chat
Completions request can be marked, and `NONE`.

Support varies by model. A rejection that names a cache field therefore latches
breakpoints off for that provider and model and retries once without them, so a
request that would work without them does not fail.

`TranscriptCompactor` folds the run's transcript when the prompt reaches
`compaction.trigger` of the usable input budget, 0.80 by default. It keeps a
verbatim head, because caching matches a leading prefix. It targets well below
the trigger, so a run does not fold every turn. A fold the prompt does not need
is skipped when it reclaims less than a fifth. Nothing switches compaction off
for the rest of a run: a fold costs no request to measure, so every turn past
the trigger measures it again.

`TranscriptCompactor.forRun` makes the compactor of each `ConversationRun`. It
pins the run's first turn and the last entry of each part of the opening: the
restored session's conversation, then an interrupted run's transcript. A fold
keeps a pinned entry wherever it sits, and puts one marker in place of each run
of entries it gives up. The compactor moves the pins as a fold moves their
entries. A marker that a later fold gives up adds its own count to the new
marker. Without the pins, a fold in a restored session would keep the oldest
restored entries as the head and give up the run's request.

`ConversationRun` also pins any entry a step appends to the transcript itself,
with `keepEntries`. That is chat's first analysis, which holds the request, and
a chat opened without a request reaches it some turns into the run. A fold keeps
every entry of the turn being answered, not only the newest entry, because a
message the person sent while the step ran can follow the step's prompt.

`ModelTurn` holds the compactor back while `IterationProgressGuard` sees
repeats, because a rewrite of history under a model that goes in circles removes
the context that would let it notice. It waits only while the prompt fits; a
prompt over the budget is folded regardless. A drop is safe here specifically
because `ActionLoopGuard` and the action history live in the context map and
stay out of the transcript.

`PromptSize` measures every limit in the configured model's own tokens.
`TokenCalibration` keeps each model's characters per token, set by
`TokenRatioFeedback` from the latest attempt's reported input tokens. A request
with a picture sets nothing, because the picture's tokens have no characters.
The ratio never exceeds the standard four, so a coarse tokenizer is not
undercounted while no count is known.

`LLMErrorMapper` maps a 4xx that names the context length, or any 413, to
`LLMContextOverflowException`, with the provider's token count when the body
gives one. A count too large to read counts as none. `TokenRatioFeedback` lowers
the model's ratio from that count. Each loop then makes its prompt smaller and
asks again:

- The chat loop calls `TranscriptCompactor.fitAfterRefusal` once. A second
  refusal ends the run.
- The classic agent calls `AgentHistoryFit.fitAfterRefusal` once.
  `AgentHistoryFit.fit` runs before every step on the chat loop's trigger and
  target, and it leaves out the oldest outputs.
- `ModelReasoner` throws `PromptTooLong`. The harness's `WindowedTranscript`
  gives up older tool answers after every refusal, until no answer is left to
  give up.

`PromptBuilder` and `ResumedContext` also measure with `PromptSize`.

`WindowedTranscript.fitBeforeAsking` compacts on the size of the next request:
the latest prompt as its reasoner counted it, plus what was said since at the
same tokens per character. `Completion.promptTokens` and `Reply.promptTokens`
carry one attempt's count, because `tokensIn` is billed once per attempt.
`Harness` calls it before every request, because one round can read many times
without acting. It compacts to half of `HarnessLimits.compactionTokens`, which
`HarnessRun` sets to `TranscriptCompactor.triggerTokens()`. It ignores
`compaction.enabled` and `compaction.target`. A compaction cuts the earlier
statements of where the run stands to a stub, because the new one replaces them.

The chat loop builds one string that embeds a command's output and another that
embeds it again. An append of both puts every result in the prompt twice.
`StepOutput.condenseForTranscript` drops the first copy only when the
entry appended straight after it provably contains the body, so nothing is lost.
It removes text that is not sent yet and leaves sent text alone, so the prompt
stays append-only. On a four-turn run, prompts are 28% smaller from turn 2, and
turn 0 is byte-identical.

`ai/PromptBudget` holds the input budget that every prompt is measured against:
the window, less `OutputWindow`'s room for the reply, less a margin. The chat
loop, the classic agent, `ResumedContext` and `PromptBuilder` all read it.
`PromptBuilder` counts the composed system prompt against the budget before it
cuts the user prompt, and the cut never goes into the opening that holds the
request. `PromptBuilder.buildPrompt` is the user prompt that `edit` and
`multiedit` send, so the files a builder holds reach the model. `edit` loads the
files that its `identify_files` step names too. It counts a file as read for
`ReadBeforeEdit` only when `PromptBuilder.showsWhole` finds the whole file in
the prompt it sent.

`PromptBuilder` appends `CADET.md` before the code files. An oversized context
would push the files past the budget, `UserPromptBudget.cut` would drop them,
and the prompt would describe the project and contain none of its code.
`UserPromptBudget.boundProjectContext` caps the context at a quarter of the
budget for that reason.

`ai/ContextWindow` resolves the input budget. It takes the first of these that
gives a window:

1. the window given by hand for the provider and model (`ai.modelContextTokens`,
   keyed `provider/model`);
2. `ai.contextTokens`, which applies to every model;
3. the model's published context length from the models.dev catalog;
4. the window that catalog publishes for the model's name anywhere in it;
5. 64K for an endpoint nothing publishes at all.

CadetCoder announces the 64K fallback when it uses it, because a window that is
only assumed is the usual cause of a prompt "too large to send".

The catalog is keyed by the provider that serves a model and does not list
gateways. `ModelCatalog.findServedModel` therefore asks the provider the request
goes to, and then the vendor the model id names. `commandcode` with
`deepseek/deepseek-v4-flash` resolves to deepseek's own entry. When the prefix
is a brand and no provider id, as `z-ai/glm-5.3-flash` is, that misses too, and
`ai/catalog/ContextByModelName` looks the model's own name up across every
provider.

The name is listed once per provider that serves it, so a pair nobody publishes
is still a model many providers describe. The window published most often is
taken, and ties go to the wider one. The provider called is believed over the
rest whenever it publishes anything under that name.

`ai.maxTokens` is what the model may generate and goes out as `max_tokens`.
`ai.contextTokens` is what the model can accept and is what the prompt is
budgeted against.

### Images and message shape

A dropped file whose bytes are a picture is read into a `PromptImage`, under a
marker that says `image`, so the line shows what was offered.
`ShellPastes.picturesIn` reads the pictures back out of the line the user
submitted, because a deletion of the marker is the only way back out of a drop.
`ShellSubmission` hands them to `PromptAttachments` for the duration of the
turn's command thread.

`CompletionService` attaches the pictures to the first request that goes out.
That is the same single point that composes the system prompt, so a command
added later carries an image without any code for one. They are cleared once a
completion comes back, so later iterations of the agent loop do not pay for the
picture again. They are cleared again when the turn ends.

`PromptData` carries the images beside the prompts and keeps them out of the
prompt text, because an image is not text on any wire that takes one. Each
backend encodes it in its own shape:

| Backend | Image shape |
| --- | --- |
| `AnthropicBackend` | a base64 `source` block |
| `GoogleGenerativeAIBackend` | an `inlineData` part |
| `AmazonBedrockBackend` | a Converse `image` block |
| `OpenAICompatibleBackend`, `OpenAIBackend`, `LlamaServerBackend` (Chat Completions) | an `image_url` part that holds a `data:` URL |

Each backend also names the formats its API documents. It overrides
`LLMBackend.imageMediaTypes` with one of the sets in `net/ImageMediaTypes`:

- `GEMINI` (PNG, JPEG, WebP, HEIC and HEIF, no GIF) for
  `GoogleGenerativeAIBackend`;
- `PNG_JPEG_GIF_WEBP` (no HEIC or HEIF) for every other backend:
  `AnthropicBackend`, `AmazonBedrockBackend` and the three Chat Completions
  backends;
- `NONE`, the default in `LLMBackend`, which is the safe answer for a backend
  added later.

The answer is a set, because the wires disagree about formats as well as about
images. A format a wire does not take is refused along with the request it
arrived in. The sets live in one file so that the backends that agree cannot
drift apart.

`PromptImage.MAX_BYTES` is the largest file that can be attached. It is three
quarters of `MAX_ENCODED_BYTES`, because every provider states its limit on the
base64 string and not on the file. The lowest published limit is the 5 MB that
Anthropic takes on Amazon Bedrock and on Google Cloud.

`ImageChannel.fit` is asked before every request. It drops the images and warns
once in any of these cases:

- the wire has nowhere to put one;
- models.dev says the model does not read them;
- the wire does not take the format a particular image is in. This case drops
  only the images it names and sends the rest.

A model the catalog does not know is allowed to try, because the catalog is
cached and never complete. That is also what lets a local multimodal model on
llama-server receive a picture.

`ChatCompletionMessages` is the one place the Chat Completions message shape
lives. `OpenAIBackend` and `LlamaServerBackend` build their bodies as a map and
let Jackson serialize it, so they can carry a content part and need no escaper
of their own. Both log the whole payload, so they log a copy built by
`ChatCompletionMessages.elided`, which keeps the shape and drops the bytes.
Otherwise several megabytes of base64 would be redacted, measured and written to
a file that outlives the session.

On the Chat Completions protocol the roles are the template, so no chat template
is rendered into a request. The server reads `system` and `user` and applies the
control tokens the model was trained on. That is the one rendering that can be
right: OpenAI knows its own models, and llama-server reads the template out of
the GGUF it loaded.

A chat template rendered into a single `user` message would break a request in
three ways, and `ai.chatTemplate` defaults to `chatml`:

- The model gets its own control tokens as literal text, such as
  `<|im_start|>system ... <|im_end|>`.
- The system prompt arrives with the user's role, and the server templates the
  result a second time.
- An attached image turns the first message's content into a parts array, and a
  provider that joins message contents as strings refuses the request.

`ai/templates` and the `ai.chatTemplate` setting exist for a local model that is
fed a raw prompt in place of a `messages` array. Nothing on these three wires
reads them. `PromptData.formattedWith` is called only by `LocalAIClient`'s
verbose trace; a wire that sends one string would be its real caller. No command
sets the template, because a choice of template changes nothing a request
carries.

### Requests, retries and timeouts

Every HTTP request is built with `net/HttpRequests.to(uri)`, and a test holds
every call site to it. A plain `http://` address is sent HTTP/1.1. On such an
address `HttpClient` otherwise asks for HTTP/2 with `Upgrade: h2c`. A model
server run by uvicorn (vLLM, SGLang) then never reads the body and refuses every
completion with "Field required ... 'loc': 'body'". Over TLS the version is
agreed in the handshake, so HTTPS keeps HTTP/2.

`ai/metrics/` records the cached and new input split, output tokens, duration
and a trailing-window throughput rate. It hooks into `ai/CompletionAttempts`,
which `CompletionService.complete` puts every completion through. Backends
publish whatever usage the provider reported through `ReportedUsage`, and
CadetCoder uses those counts verbatim. `TokenEstimator`, at roughly four
characters per token, is the fallback for providers that report none. Limits use
`PromptSize` instead; see compaction above. A leading `~` marks an estimate, so
nobody mistakes it for a billed figure.

`TokenUsage` holds the per-provider arithmetic, which genuinely differs:

- OpenAI and Gemini report a total input that already includes the cached part.
- Anthropic and Bedrock report the cached figures separately and additively.

Three separate limits bound a request:

| Limit | Default | Setting | What it bounds |
| --- | --- | --- | --- |
| Connect timeout | 10 s, at most 300 s | `cadet.llm.connectTimeoutSeconds` property | the connection, so an endpoint that is down is reported quickly |
| Completion timeout | 300 s | `ai.completionTimeoutSeconds` | the wait for response headers |
| Response deadline | 600 s, at most 3600 s | `cadet.llm.responseDeadlineSeconds` property | the whole exchange, through `BoundedHttp` |

For a blocking completion the header wait is the whole generation, because a
provider sends no headers until the model finishes its reply.
`OpenAICompatibleBackend`, the Chat Completions connectors' wire, asks for a
stream first (`net/CompletionStream`), so a reasoning model's thinking arrives
while it is thought. `-Dcadet.llm.streaming=false` turns that off for a run, and
`StreamRefusals` remembers a provider and model that refused the parameter, so
they are sent the blocking request from then on. The response deadline is the
only thing that stops a body that stalls mid-flight. `AbstractLLMBackend` reads
both properties and ignores a value outside its range.

A reasoning model charges its thinking to `ai.maxTokens`, the same budget as its
answer. When it spends it all before it writes anything, the reply comes back
with `finish_reason: length`, empty content and a reasoning field that holds an
unfinished thought. `ChatCompletionContent` reports that and does not hand the
thought back as the answer. How long a model thinks varies with what it is
asked. A budget that is too small therefore fails some turns and not others,
which reads as an unreliable provider.

`ai.maxTokens` is therefore `0` by default, which means no ceiling is sent.
`net/OutputBudget` holds that rule, and every wire that may omit the field omits
it. Anthropic's Messages API is the exception, because it requires `max_tokens`
and refuses a request without one. That backend sends the model's own published
output limit instead, read from `ai/OutputWindow`.

`ai/OutputWindow` answers how many tokens the model may produce, which is a
separate question from what the request asks for. `PromptBudget` needs it to
hold room back in the input window for a reply nobody wrote yet.
`PromptBudget.replyReserveTokens` caps the reserve at half the window, so a
model whose published output limit is its whole context cannot leave the prompt
nothing.

An interruption is `LLMException.Kind.STOPPED`, never `TRANSPORT`. A transport
failure is retryable, and `RetryPolicy` retries a retryable failure with no
attempt limit by default. A stop reported as a transport failure would therefore
never end. The wait between attempts runs in 200 ms slices that check
`InterruptSignal` and the thread's interrupt flag, so F2 ends a 30-minute wait
at once.

`TransientPayload` decides whether a 200 that yielded no completion is a
transient failure. It reads failure wording only inside a top-level `error`
node, never across the body. A completion's text is arbitrary: a correct answer
about rate limits contains every word a naive scan looks for, and a retry would
discard a good response and bill it again.

`TransientPayload` splits an unparseable body the same way. A body that opens as
JSON was truncated in flight, so CadetCoder retries. A body that never was JSON
is the wrong endpoint, which is terminal, and
`unparseableSuccessBodyThrowsProtocolFailure` still holds.

The JDK's request timeout bounds the headers and leaves the body unbounded: a
two-second `HttpRequest.timeout` lets a six-second body through. The header wait
and the body wait are therefore two separate budgets. Without the second, a body
that stalls after the headers blocks forever, and the run freezes with no
timeout and no retry. `BoundedHttp` sends a blocking request with `sendAsync`,
so that the body wait can be bounded at all, and `BodyWatch` closes a streamed
body that outlives the deadline. Cancellation closes the socket, so no
connection leaks.

Retries happen under one `RetryPolicy`: `net/RequestAttempts` retries a
blocking send, and `OpenAICompatibleBackend.completeStreaming` retries a stream.
`jdk.httpclient.enableAllMethodRetry` is deliberately left unset. It would
repeat failed POSTs inside `send()`, invisibly and without regard for
`Retry-After`, on top of those loops. That would make each attempt an
unpredictable number of requests.

`LLMErrorMapper` maps a 429 to `LLMAccountLimitException`, kind
`ACCOUNT_LIMIT`, when the body says that the account cannot pay. That kind is
not retried. `net/ZaiPlatform` reads the business code in `error.code` for the
four Z.ai and Zhipu AI connectors, because those platforms send an empty balance
or an expired plan as a 429. `ProviderErrorBody.quotaRanOut` reads an
`insufficient_quota` code or type from any provider.

### Output

`ui/Glyphs` owns the console markers. Each has an ASCII fallback for a terminal
that cannot render Unicode:

| Marker | Unicode | Fallback | Method |
| --- | --- | --- | --- |
| success | `✓` | `[OK]` | `successMarker` |
| warning | `⚠` | `[WARN]` | `warningMarker` |
| error | `✗` | `[ERR]` | `errorMarker` |
| info | `ℹ` | `[i]` | `infoMarker` |
| header | `▎` | `=== … ===` | `headerMarker`, `headerCloser` |
| sub-header | `▸` | `-- … --` | `subheaderMarker`, `subheaderCloser` |
| iteration | `•` | `[*]` | `iterationMarker` |

`printInfo` emits a notice alone, without `ℹ`. That marker has one job, which is
to make a Markdown fence inert (see rule 3 below and
`MarkedText.nestedUnderStep`). A notice
therefore classifies as ordinary text, so in the shell it is drawn in the normal
text colour.

`ui/Glyphs` supplies every marker. `ui/ThemedOutputFormatter` puts most of them
on a line, and a few shell views such as `ShellWelcome` and `ShellHelp` write
their own. `ui/OutputLineStyler.classify` is the only thing that reads one back.
Two other places depend on that contract and must move with it:

- `commands/ShellTranscript.cleanSubheader` strips the sub-header marker to
  title a nested section.
- `ui/MarkdownRenderer` lets a classified line through untouched and does not
  parse it as Markdown.

A sub-header is structural, because it opens a `Tab`-navigable section in the
shell. A change to its shape without a change to both parsers silently makes
agent steps impossible to browse, with no error.

Four rules set the layout of an agent run's transcript. Keep them together,
because together they keep a run's structure visible.

1. `ui/ProseMeasure.READABLE_COLUMNS` caps how wide prose is drawn, whatever the
   terminal offers. Code, tables and captured command output keep the full
   width, because their line breaks are part of what they say.
2. `printIteration` prints a blank line above the marker. That blank line
   separates one turn from the next.
3. `printOutputBlock` indents what a command printed and adds no marker. The
   text already carries the markers of the command that printed it. In the
   shell, the block is sent as program output (see below). Elsewhere, a block
   that holds a Markdown fence is marked on every line instead, so no fence can
   pair with a later one and swallow what follows.
4. A step's stated reason goes on a continuation line of its announcement and
   never on a line of its own. A step's outcome is marked as a success or a
   warning. Between them, a run's marked lines are its structure and its status,
   and everything else it prints is unmarked prose.

`ui/CollapsedOutput` defines the two markers that wrap what the live console
leaves out. `commands/StepOutput.printForConsole` writes them around a command's
output. `CollapsedOutput.hiding` writes them around the run's bookkeeping:

- the iteration line in `commands/ModelTurn`;
- the request metrics and retry-cost lines in `ai/RequestReport`;
- the record of a step that worked in `ChatActionStep` and `ClassicAgentAction`.

`ui/ThinkingView` writes them around a reasoning model's thinking.

A step that FAILED keeps its record on screen. That record is marked as a
status, so that one column can be scanned for the place a run went wrong.

`ui/ProgramOutput` defines two more markers. They wrap what a program printed or
what a file holds, and `MarkdownRenderer` reads nothing between them as
Markdown. The shell renders a result as Markdown because the model writes its
answers in Markdown. A program does not: in `git diff` output a line that starts
with `-` or `+` is a removed or an added line, and read as Markdown both became
the same bullet. A line inside the run that carries one of the tool's own
markers keeps its style. These write program output through `ProgramOutput`:

- `printOutputBlock`, which covers a step's output and `job output`;
- `bash`, `diff`, the git status in `commit`, `context show` and
  `notebookread`;
- the lines of a file in `read` and `multiread`, and the matching lines in
  `grep`;
- the echo of a step's captured output in `ActionRun` and `ClassicAgentAction`.

A command that prints line by line opens a run with `ProgramOutput.open()` in a
try-with-resources block; closing the `ProgramOutput.Block` prints the closing
marker however the command ends. A code block that
a model left open ends at either marker.

Both marker pairs follow the same rules. They are printed only when
`CollapsedOutput.isSupported()`, so neither a plain console nor output collected
for the model ever sees them. `CollapsedOutput.strip` removes both from what is
logged. `ShellTranscript` opens no section inside a collapsed run. A section
opened inside program output starts with `ProgramOutput.OPEN`, so the run goes
on in it.

`commands/ShellTranscript.routeCompleteLine` stops the filing of a sub-header as
a new section while a collapsed run is open. A command prints sub-headers of its
own; `multiread` heads every file it reads with one. Each such sub-header would
otherwise open a section that takes the rest of the output out of the segment
with the opening marker. The body would then show in full while the marker had
nothing left to hide.

`commands/ShellConsoleRenderer.bodyLines` is the only thing that hides what lies
between the markers. The live view drops what lies between them, and a focused
result keeps it, which is what makes a result worth a click. Markers are written
only when `CollapsedOutput.isSupported()` says a renderer will read them back,
so a plain console and a worker's collected output never carry them.
`CollapsedOutput.logAsSaid` strips them before the session log is written. A
plain console keeps the head of the output and counts the rest instead, because
there is nothing there to open.

A display call reads the configuration to decide verbosity, colour and theme.
Any part of that can be absent while the application starts or under a test
double. Every path that reads configuration in order to decide how to print
falls back to defaults and does not propagate the failure, so output never fails
its caller.

The steps of the shell's exit (`commands/ShellExit.step`) and of `Main`'s
shutdown hook (`ExitSteps.step`) each catch `Throwable`. Shutdown is where a
`LinkageError` surfaces, because a class that nothing loaded before then may
fail to load at that point. An `Error` is not an `Exception`, so a narrower
guard lets it escape, and the session ends with a stack trace over a terminal
still in raw mode. Nothing in a cleanup step is worth a failed exit. The shell
writes what went wrong to the debug log, and the hook writes it to `System.err`.

Every other hook registers through `util/ShutdownHooks.register`. A logger or
the output router can first be created inside `Main`'s hook, and the JVM refuses
a new hook during shutdown with an `IllegalStateException`, which would
otherwise escape the logger's start and leave the session unsaved.

`Main`'s hook saves the session only when this run opened one
(`Main.startedSession`, through `OnFirstUse.ifMade`). `SessionOptions.open`
opens it at start-up only for `--continue` or `--resume`; otherwise the first
command that needs it opens it. A save writes only when the session differs from
what `session.json` holds, ignoring `lastModified`, because a stamp moves the
session in the recency order `--continue` reads. A session that started only
because the run began in a new directory stays in memory until it holds
something, and so does the notice about it, so the next run back in the other
directory still finds its own. A session that holds nothing is archived only
when the user switched to it with `session new` or `session resume`.
`SessionStore.getMostRecentSession` skips empty sessions, and
`session/SessionArchive.prune` deletes them first.

`SessionLogger` ends the log of a run that took no input and left the session
as it found it (`SessionStore.changedSinceStart`) with
`SESSION_ENDED_COMMANDS_ONLY`. `logging/SessionLogRetention.prune` deletes those
logs first, because the limit counts runs, and twenty runs of `cadet ls` would
otherwise delete the log of every conversation before them.

A step's output prints through `OutputFormatter.printOutputBlock`. It is console
text and no source, so a Markdown fence is wrong twice: the shell renders an
unlabelled fence as a block titled `code`, and the fence is copied along with
the text. Verbosity never suppresses the block either, because a step's own
diagnosis of a failure leads it.

A failure names the invocation once. `ChatActions.announce` prints the command
and its arguments before the dispatch, and `CommandOutputVisibility.summarize`
repeats them only when the command's whole output stands in between. The step
result carries the reason alone. For the same reason a nested run prints no run
title of its own, which is why `IterativeExecutor.announce` checks
`isModelDrivenWork`.

`ui/CommandOutputVisibility` decides how much of a command's output reaches the
console. `commands/CommandOutputBudget` decides how much reaches the model.
Elision for a reader must never shorten what is sent, and the console's elision
notice is never part of the captured text.

The model-facing backstop sits above every per-command limit, so those stay the
limits that normally apply. That covers the line count of `read`, the total of
`multiread` and the character cap of `bash`. The backstop catches pathological
output alone. It says how much it dropped and that a re-run will not help.

Two console routes carry AI-run command output, and both are gated:

- the echo in `ActionRun.dispatch` for chat and in
  `ClassicAgentAction.executeCommand` for the classic agent loop;
- the step-output block in `StepOutput.printForConsole`.

The step block is truncated and never suppressed, because a step's own
diagnostics lead that same message. The step result also carries the command's
own diagnosis, so a reader sees the reason a step failed under the same elision
rules as any other command output.

`OutputRouter` captures output by replacement of `System.out` for the whole
process. That suits one run and is useless for several, because interleaved
lines cannot be sorted back out afterwards. `OutputCapture` installs a
thread-local sink for the duration of a worker, so each worker's transcript is
its own. It restores the previous sink and does not clear it, so a nested
capture cannot detach its owner's.

`ui/StyledLineBreaker` drops whitespace at the start of a line the wrap created.
`MarkdownRenderer` keeps the indent the source line had
(`PlainLineWrap.leadingIndent`) on its first line and on every continuation,
because a lost indent turns every aligned block the CLI prints into ragged
prose.

### Model-driven commands

A command a model dispatched never stops to ask the user anything.
`ModelDispatch.run` wraps the dispatch in
`InteractivePrompts.asModelDrivenWork`, which makes `InteractivePrompts.isOn()`
false for that thread. `edit`, `multiedit` and `refactor` then take the path
they already have for a run with nobody to ask. The reason is mechanical: the
command's console output is collected, so its question reaches the transcript
while the bare input prompt reaches the screen. The run would then block on a
prompt the user cannot read.

`isOn()` answers the same way whenever `OutputCapture.isCapturing()`, whoever
asked. A question nobody is shown is not a question, and an unanswered
confirmation is denied, so the exchange would only cancel the step.
`InteractivePrompts.carrying` also carries the scope across a thread handover,
and `ThreadHandover` applies it alongside the other per-thread state it carries.

Every interruptible command runs on a thread of its own. Without the carried
scope, that thread would read the `cadet.interactive` property, which is true
inside the interactive shell where an agent loop runs. `commit`, `edit` and
`refactor`, all interruptible, would then put a confirmation to a user who never
sees it. The confirmation would be answered no on that user's behalf, and the
model would hear that its commit was declined.

Two more rules hold the same line:

- `ActionRun` collects through `CapturedRun` and never swaps `System.out`, so
  every `OutputCapture.isCapturing()` check answers correctly.
- `UserAsk.inputPrompt` puts the question on the input line itself, so no
  surface can show a prompt without its question.

### Interactive shell

Live request state is rendered once, on the top line. It carries the spinner,
the command in progress and the elapsed time of the request. Nothing else
repeats it. Where you are in the view is a separate question: live at the tail,
scrolled back, focused on a result or pane, or in select mode. That question
stays useful while a request is in flight. `ShellStatusBar.state` answers it,
and the console draws that answer in its own top-right corner.

The bottom rows hold the keys, which are reference material and the same shape
every frame. A full-width rule opens that region, as one opens the input line
below it, so the keys do not read as one more line of the transcript. A region
only one row high keeps the keys and drops the rule.

Nothing in the transcript is drawn to the terminal's width. Borders, full-width
rules and per-line gutters all read well on screen, and all of them are copied
along with the text. The code draws the shell as follows:

- Each console region carries a one-row heading, drawn by
  `ShellWidgets.sectionTitle`, and no border. That covers the live transcript, a
  focused result, the list of panes, a job pane and a worker pane.
- A result opens with its own heading (`ShellHeadings.resultHeading`):
  the status mark and the request as typed. A blank line above the heading
  separates it from the result before; the first result has no blank line above
  it.
- A code block shows its language, dim, on a line of its own, with a blank line
  above and below (`MarkdownRenderer`). Code lines carry no
  gutter. A Markdown thematic break renders as an empty line.
- Only the input line (`ShellInputLine`) and the status bar (`ShellStatusBar`)
  draw a full-width rule, `glyphs.rule(width)`. Both sit outside the transcript,
  so nothing copied out of the console carries them.

The modal help overlay (`ShellHelp`) is the exception to all of this, because it
floats over the transcript and needs edges to read as a panel.

A line sent while a command runs goes to `QueuedMessages` and never starts
beside the command. The rules are these:

- A message for the model is taken by the conversation that the shell started,
  before its next request to the model. `ConversationRun` adds it to the
  transcript as `User: <message>` (`RunTranscript.userEntry`). The agent's
  classic loop records it in `AgentState` among the actions. The harness adds it
  as a `PERSON` turn through `RunSignals.fromThePerson`.
- Only the first conversation opened on the shell's command thread can take a
  message. `QueuedMessages.open` returns `Conversation.NONE` to a conversation
  opened inside it, such as a command that a chat runs, and to any other
  thread. The agent runs its whole loop inside one step, so the executor passes
  its handle in the step context under `QueuedMessages.CONTEXT_KEY`.
- A conversation takes lines from the front of the queue only, and stops at the
  first `/command` or line with a picture. A line therefore never runs before a
  line sent ahead of it.
- A conversation calls `Conversation.delivered` once the model answers. When
  the handle closes, the console names each message that the model never read.
  Such a message stays part of the run it joined, in its transcript, its resume
  point and the session, so it is not run again on its own. Run again as well,
  it would reach the model twice.
- The classic agent keeps each message in its resume point, so `/resume` shows
  it among the actions.
- `InterruptibleRun` runs an interruptible command on a thread of its own.
  `ThreadHandover` carries `QueuedMessages.carrying` across that step, so the
  new thread is the owner while the command runs.
- Each pass of `/loop` opens and closes its own conversation, so a message joins
  the pass that is running.
- The shell's tick starts the next queued line once no command runs and no
  prompt waits. A line typed while lines still wait is queued behind them, even
  when no command runs.
- F2 drops the whole queue, because a stop ends the work the lines followed.
  Each queued line is in the history as it was queued, so Up recalls it. F2
  leaves the text being typed in place. It clears the input line only for a
  hidden prompt, so a half-typed key does not stay on screen.

`/clear` and Ctrl+L clear the console through `ShellTranscript.clearView`, which
hides every region so far and keeps it. The scrollback saved with the session is
read from the same transcript and ignores the mark, so a resumed session still
shows what was cleared. A transcript emptied on clear would erase that output
from the saved session too. The session log is written as lines arrive and is
never touched by the console. `ClearCommand` refuses a model, because the
console is the user's view of what the model did. A switch of sessions still
empties the transcript, through `InteractiveShell.reloadSession`.

`Tab` and `Shift-Tab` walk one list of panes: every worker of the most recent
run, then every background job, from `BackgroundPanes.all`. `BackgroundPane` is
what the console holds while one fills it. It is one field of one type, so the
rule that exactly one of worker, job and list may show needs no enforcement.

A worker's output is collected and not streamed, and a job's output belongs to
another process, so neither appears in the transcript at all. `workers show <n>`
and `job output <id>` both need a free prompt. During the run that started the
work, that means an interrupt of the thing you want to watch, so the panes
exist. `F5` opens the list of both at once. Up and Down pick a line and Enter
opens it, but only with nothing typed, so Enter never opens a pane in place of a
command. `F5` opens the list because Shift-Tab already walks the cycle
backwards.

A job pane reads `job.output().since(0, 0)`, never `BackgroundJob.readNew`.
There is one cursor per job, and `job output` and the model's end-of-job notice
both read through it. A frame drawn through that cursor would consume the lines
they are about to show. A view of something must not change it.

The pane redraws on the tick whenever one is open. A worker's transcript and a
job's output both grow without a change to `dirty`: nothing in this process
writes the first, and the second is a separate process. Without the tick, a pane
that watches live work would freeze the moment the shell goes idle.

A drag selects document rows, so a selection is not limited to what is on
screen. Three pieces make that work:

- `ShellConsoleView.dragScrollLines` turns a pointer at the first or last row of
  the console into a scroll, and pulls harder the further past the edge it sits.
- `documentRowNear` resolves a pointer outside the console to the nearest
  visible row. `documentRowAt` answers "nothing" there and would leave the
  selection stuck.
- `scrollWhileHeld` moves the view without release of the hold a drag put on it,
  and moves the hit map with it, so the far end of the selection does not trail
  the view by a tick.

The shell calls `scrollWhileHeld` on every drag report and again on every render
tick. A pointer that stops moving sends no more reports, and a pointer held
against an edge must keep the scroll in motion.

`ShellPastes` keeps what a paste stands for. A paste of more than one line, or
longer than `PastedText.MAX_INLINE_CHARS` (200), is kept there, and a marker
(`[#1: 42 lines]`) goes into the input line. A dropped file is kept as its path
under a marker that names the file. `ShellSubmission.submit` expands the markers
it issued and runs that, while the console, the history and the session log keep
the line as typed, with any key in it masked
(`SecretRedactor.redactCommandLine`). Only markers this session issued are
substituted, so a line that merely looks like one is sent as it reads. See
"Images and message shape" for a dropped picture.

`InputEditing` answers where the caret lands when it moves a word at a time. A
word is a run of letters, digits and underscores, which lets a path be crossed
segment by segment. `Ctrl` and `Alt` are both accepted on the arrows, because
terminals disagree about which one carries a word-wise key.

`ShellKeys.dismissal` decides what one press of Escape backs out of, in this
order:

1. the prompt;
2. select mode;
3. a selection;
4. a focused result;
5. the line under edit.

One press backs out of one thing, in that order, because the press that cancels
a question must not also drop a selection made before the question appeared. The
line comes last, because it is the only one that is not a mode. `Ctrl+U` clears
the line whatever else is in progress, which is the key the shells use. `Ctrl+C`
cannot be that key here, because on an idle shell it asks whether to quit.

F4 select mode gives the mouse over to selection. A drag selects in either mode,
so the only job of select mode is to stop a click that never moved from opening
the result under it.

The help has one source, `HelpContent`. It returns sections of rows, and the two
surfaces render them their own way: `HelpCommand` through `OutputFormatter`, and
`ShellHelp` as lines in the overlay. One source means the overlay and `/help`
cannot disagree about which commands exist or what they do. The invocation
prefix decides what is included: at the shell's prompt the keys, the mouse and
the slash rule apply, and on the command line they do not.

### Workers

`WorkerTask.prompt()` puts the shared briefing first and the per-worker task
last, so workers share a cacheable prefix. Workers never see each other's
output. Shared context makes findings comparable. Shared output makes workers
converge on whatever the first one said. `WorkerPool` returns results in task
order regardless of completion order, so "Worker 2" means the same worker every
time.

`WorkerRegistry.progress` is the one thing the shell polls directly
(`ShellActivity`). Every other activity reports itself by a print, and the
header reads the transcript's active section. Workers break that by design.
Without the poll the bar would hold the launch line for minutes, which looks the
same as a hang.

### Sessions and resumed context

`session/ResumedContext.forSession` is the shared gate that seeds a continued
run's transcript. Restored context leads every call that opens a resumed
session, the loop's turns and the calls before them alike. A seed inside
`IterativeExecutor` alone would leave the first call of a chat (`ChatFirstTurn`)
without it, and that call decides what to do with the user's follow-up. The seed
is bounded to a quarter of the prompt budget and marked as prior context. It is
gated on `isResumed()`, because an unconditional seed would drag the previous
invocation's conversation into every unrelated command that follows.

Conversation history is an exchange, recorded where each half is knowable.
`ChatCommand` records the user's request, because the user's actual words are
still separable there from the prompt they are rendered into. A record in
`CompletionService` would store the whole rendered transcript and grow quadratically.
CadetCoder drops consecutive duplicates, because a retried turn records the same
text again.

### Resume points

`session/ResumePoint` is where an interrupted run stopped. `SessionState` keeps
one per session, so it survives an exit, `--continue` and `session resume`.
`commands/ResumeCommand` starts the same command again from it.

Runs nest: each pass of a loop is a chat, and a chat's model can start workers.
`resume/ResumeScope` marks each run on its thread, and `ThreadHandover` carries
the mark to the thread that runs a command. When a run ends on
`ExitCode.INTERRUPTED`, it reports its point with `ResumeScope.stopped`. A
chat, agent or loop that ends on `ExitCode.UNREACHABLE` reports one too, but
only when it did some work, so that a failed first request does not replace an
older point. Only the outermost
run saves the session's point. A run inside it hands its point to the run
around it, which is how a loop keeps the progress of the pass it was on. A
worker saves nothing, because the workers run it belongs to saves the point.

Each command reports what a resume needs:

- `ChatCommand` reports its request, the transcript the executor held, and
  `uberChecksPassed`. `IterativeExecutor.contextAtEnd()` gives it the context
  the run ended with. `IterativeExecutor.ownTranscript` drops the restored
  session entries. It matches them in order, because a folded transcript can
  keep session entries on both sides of the fold's summary entry.
  `ResumeTranscript.bounded` keeps the latest 60,000 characters.
- `AgentCommand` reports the directory of the harness record, or the classic
  loop's actions and `uberChecksPassed`. `AgentResumeNote` turns that into text
  that follows the task, because the harness builds every request from the task.
  `HarnessRun` tells `StandardHarness` where it keeps its record
  (`HarnessRun.tellingWhereItKeepsItsRecord`) before the run starts, so the
  record reaches the point when a model request fails or is interrupted too. A
  resumed agent also reports `earlier`: the work of the attempts before it,
  which a new harness record does not hold.
- `LoopCommand` reports, through `LoopPasses`, the pass it was on, the passes
  asked for, the iterations so far, what the last finished pass said, and the
  point of the interrupted pass.
- `WorkersCommand` reports the workers of an earlier attempt that finished. The
  scope adds the state of every workers run the run started.

`ResumeScope.workersStarted` notes each workers run on the outermost scope. An
interrupt of that run cancels them, because nothing else stops a worker: it is
an agent on a pool thread. Jobs are not stopped. The scope records the running
jobs and the session's timers in the point.

Before it saves, the outermost scope passes every text of the point through
`SecretRedactor`. `ResumeBriefing` compares a running job's command in its
redacted form. The scope drops the save when another outermost scope opened
after it, or when the session changed. A scope a worker opens is not counted,
because a worker's pool thread has no scope around it. An interrupted command
gets two seconds to end before the shell takes the next command, so a save can
arrive after the user moved on.

`IterativeCommand.priorTranscript()` seeds a resumed run's transcript, so every
turn shows what the interrupted run did. `ChatFirstTurn` also puts it in the
first request, which the executor does not build.

`ResumeBriefing.restore` tells the resumed run what its interrupted run left
in the background. A job is still running only when this process holds a job
with the same id and the same redacted command. Timers live only in memory.
The point records which process holds them in `process`, and
`SessionStore.saveSession` refreshes them while that process runs. A point
from another process, or from a session opened again, has its timers set
again. `loadSessionById` clears `process`, because leaving a session cancels
its timers.

`ResumeCommand` checks that the run can start before it starts it, and keeps
the point when it cannot. It clears the point when the resumed run ends by
itself. After `ExitCode.INTERRUPTED` or `ExitCode.UNREACHABLE` it leaves the
point alone, because the run saved a new one or did nothing that replaces it.
`resume` is in `ModelDispatch.STARTS_A_LOOP`.

Only the interactive shell saves resume points. A one-shot command's `Ctrl+C`
ends the process before any run can report where it stopped.

### Providers and credentials

`ai/providers/` declares the connectors and the four wire protocols they speak,
as `ConnectorProtocol`:

- `OPENAI_CHAT`, OpenAI Chat Completions, implemented by
  `net/OpenAICompatibleBackend`;
- `ANTHROPIC_MESSAGES`, Anthropic Messages, implemented by
  `net/AnthropicBackend`;
- `GOOGLE_GENERATIVE_AI`, Google Generative AI, implemented by
  `net/GoogleGenerativeAIBackend`;
- `BEDROCK_CONVERSE`, Bedrock Converse, implemented by
  `net/AmazonBedrockBackend`.

`net/ZaiPlatform` holds the ids of the four GLM connectors (`zai`,
`zai-coding-plan`, `zhipuai`, `zhipuai-coding-plan`) and the Z.ai business
codes. The ids match the models.dev catalog.

A connector built with `ProviderConnector.listingModelsLive` takes its model
ids from the provider's `{base}/models`, because the account's plan decides
which models a key may call. The four GLM connectors are built that way.
`ConnectorSupport.models` asks the provider only when a key resolves, and falls
back to the catalog when the provider gives no answer. Each listed id is
described by `ModelCatalog.findServedModel`. That method also searches the
connector's related catalog ids, so a model that the plan's catalog entry does
not name still gets its name and window from the platform's entry. The
`models` table and `models find` take these connectors' models from the catalog
through `ConnectorSupport.modelsWithoutThePlan`, so a key shared across the two
platforms goes only to the connector the user names.

`ai/catalog/` loads and caches the models.dev catalog. `auth/CredentialResolver`
resolves a connector's key, and takes the first of these that is set:

1. the saved key for that provider;
2. the legacy key field in the configuration;
3. the first environment variable, in order, that the provider declares and that
   is set.

`LocalAIClient` and `APIClient` serve as the fallback when no connector is
selected.

The `models` command counts a connector by what it will actually list, whatever
the catalog carries. A connector the catalog does not carry is asked at
`{base}/models` through `ProviderModelListing`. That class caches each answer
by URL and by a SHA-256 digest of the key. It keeps a list for the life of the
process, and logs a failure at debug level. The `models` table and `models find`
reuse a failure from the last minute. A list of one connector asks again after a
failure. The class drops a listed id that holds a C0 or C1 control character,
and strips those characters from a listed name. A connector that
publishes its own list and did not answer prints `-`; a connector with no models
prints `0`. `models find` searches those connector-published lists before the
catalog.

The summary of `models` ends with the two numbered steps that select a model,
and a listing of one connector ends with the `models use` line for it.
`models current` names the input window beside the provider and model, with the
source `ContextWindow` resolved it from. So a window that came from the catalog
at large can be seen before a request is refused as too large.

A choice of model for a connector whose default address is on this machine,
which is `local`, first asks where its server runs. `models select`,
`models use local` without a model, and `login local` all ask.
`commands/ServerAddress` reads the answer as `host:port`, a bare host or a full
URL, and takes any part left out from the address in use. So `192.168.1.20`
means the same port and path on another machine, and Enter keeps the address.

The model list is fetched from the address given, and `ActiveModel.apply` saves
it as `ai.providerOptions.<id>.baseURL` together with the model.
`models use local <model>` asks nothing.

The picker lists every model the connector offers. Any model id can be typed in
place of a number, since a server may serve models it does not list. When the
catalog publishes no window for the model chosen and none was given before, the
picker asks for it, and Enter keeps the assumed 64K. The answer is saved in
`ai.modelContextTokens`, so it applies only to that model.

These commands set a model's window:

- `models context <tokens>` gives the window of the active model, and
  `models context clear` removes it.
- `models use <provider> <model> --context=<tokens>` gives the model and its
  window on one line.
- `config ai.modelContextTokens.<provider>/<model> <tokens>` gives any model its
  window.

Everything after `modelContextTokens.` is the key, because a model id such as
`qwen2.5-coder` holds dots of its own. The warnings about an assumed window and
the compactor's advice name `models context`.

Lists the user chooses from are shown whole. `session list` lists every session
unless a count is given. A path that is not found lists every file that matches
it, and any of them can be chosen by number.

Instructions are printed whole too, and the console wraps them. That covers the
step line for each command the model runs (`CommandOutputVisibility.describe`),
a session's first instruction in `session list`, a run's task in `runs`, and a
worker's task. Only the one-row bars fit text to their width: the header, the
status bar, the activity line and region headings.

`ai.zeroDataRetention` defaults to on. It applies each connector's
`DataRetentionControl` on every protocol the connector speaks, as headers, body
fields, or both. The control records what the provider can actually promise, as
`ZERO_RETENTION`, `NO_STORAGE` or `NONE`. OpenAI's `store: false` does not give
the guarantee that `x-cmd-zdr` of Command Code and `provider.zdr` of OpenRouter
give. A report of it as one would be worse than a report of nothing.

`net/AuthHeaders.apply` turns a connector's credential into a header, and it
reads the connector's declared `AuthScheme`. A second copy would let a provider
be authenticated correctly for one request and not for another. Only Bedrock's
bearer key and the legacy `OpenAIBackend` behind `APIClient` set
`Authorization` themselves. `AnthropicBackend`
therefore takes the scheme and does not hardcode `x-api-key`, because
`ModelWire` lets a gateway speak the Messages shape for the Claude models it
resells. Command Code declares `BEARER` and routes `claude-*` to that protocol
through `CommandCodeWire`.

`net/ConnectorRequests` holds a `Supplier<String>` in place of a key, and reads
it for every request it sends. A fixed key is a supplier that returns the same
string. A GitHub Copilot token lives about twenty-five minutes, while the client
stays cached until the model or the login changes.
`ConnectorClients.copilotCredential` therefore hands down a
`ProviderCredential` whose supplier mints a new token through
`GitHubCopilotAuth.getValidCopilotToken` when the token comes within
`REFRESH_MARGIN_SECONDS` of expiry. Without it, any run longer than the token's
life fails with 401s, which `RetryPolicy` rightly refuses to retry.

`ChatCompletionContent` reads the reply out of a Chat Completions response, for
every backend that speaks that protocol. `message.content` is documented as a
string and frequently is not one:

- It arrives as an array of content parts, which is the shape this client itself
  sends for a cache breakpoint.
- It arrives null beside the text, which then sits under `reasoning_content`,
  the field DeepSeek's API documents for a reasoning model.
- It arrives null with the text under `reasoning`, the spelling OpenRouter and
  several gateways use.

Content wins whenever it carries text, and a reasoning field is read only when
content does not. `AnthropicBackend` makes the same call for a reply of thinking
blocks alone. When no text exists anywhere, the error names the reason from
`finish_reason` or `stop_reason`. An exhausted output budget, a filtered reply
and a tool call each want a separate action from whoever reads it.

A connector that was never told where it lives is unavailable, and never
available at a nonsense URL. Both Cloudflare connectors read `accountId` and
`gatewayId`, and fall back to `CLOUDFLARE_ACCOUNT_ID` and
`CLOUDFLARE_GATEWAY_ID`, the way `region` reads `AWS_REGION`. They fail closed
when neither is set, as `azure` does. An explicit `baseURL` is enough on its
own.

### Search and context gathering

`ContextEngine.find` takes what a user or a model wrote as plain text, and no
query language. The text goes through the index's own analyzer, and the terms it
yields become one `SHOULD` clause each, so Lucene's `QueryParser` never sees it.
That settles two failures at once:

- No character is syntax, so a `/` in a file path is plain text and does not
  open a regular expression.
- `ContentQuery.forText` counts the clauses as it makes them and caps them at
  `MAX_QUERY_TERMS` (256) and at Lucene's own clause limit, so a request longer
  than 1,024 terms is searched and not refused.

Do not escape the text in a caller, because the analyzer already reads it as
plain text.

`ContextEngine.find` returns `ContextMatch`, which carries a project-relative
path, the score, and the matching lines with their numbers. `RelevantLines`
picks those lines by a tokenisation of the content with the index's own
analyzer, so what is shown is what Lucene actually hit. The bounds live where
the content does, as `MAX_LINES_PER_FILE` and `MAX_LINE_CHARS`, so the three
callers cannot disagree about them. `SearchReport` renders a result in the shape
`grep` uses, because the two commands answer the same question by separate
means.

`GrepExpression.compile` searches for a pattern that does not compile as a
regular expression as plain text instead, and says so. A pattern that does not
compile is by definition not a valid expression, so no search that works changes
meaning, and what is left is the text the caller wrote. So `grep placeBuy(`
searches for the text `placeBuy(` in one turn.

`\|` in a `grep` pattern means "or", as in GNU grep
(`GrepPattern.withBarsAsAlternation`); a literal bar is `[|]`. Java reads `\|`
as a literal bar, and models write `\|` for alternation, as in
`tv.args\|tv.heap`.

`MultiReadCommand` reads N files in one call and is the advertised preference
over repeated `read`. It delegates each file to `ReadCommand` on purpose, so a
batch cannot bypass path resolution, project-boundary enforcement or the
credential-file refusal. Its three budgets always report what they dropped.

`UserAsk.requiresUserInput` takes the audience a step declared, and otherwise
examines the prompt alone (`QuestionWording`). It never consults command
output. Output is data. It can contain any text the filesystem
or a subprocess produced, and that includes this application's own confirmation
prompts. A read of it as protocol would let a `read` or `grep` over this
repository turn the model's instruction format into a question aimed at the
user.

A prompt that names the response contract is addressed to the model whatever
else it contains, and that check runs first. The contract is `ACTION_START`,
`SUCCESS:`, and retry, skip or stop. The prompt quotes the user's own request
back to it, so a request such as "please specify the format" would otherwise
read as a question from the application.

`ai/parsing/ToolCallParser` reads a tool call the model wrote in its own trained
notation. The prompt asks for an `ACTION_START` block. A model trained to call
tools reaches past it for the notation its vendor taught it, because the command
catalog in its prompt reads to it as a list of tools. Without the parser, such a
reply counts as a format error, and the run ends after two re-prompts.

The notations live in `ai/parsing/toolcalls`, one reader each:

- DeepSeek's DSML in both its V4 and V4.1 spellings;
- the token-delimited calls V3 and R1 write;
- the `<invoke name=...>` tags Claude writes, and the many variants of them;
- the JSON call behind `<tool_call>`, `[TOOL_CALLS]`, `<|python_tag|>` or
  `<function=...>`;
- the Harmony channel header GPT-OSS writes.

Every reader produces a `ToolCall`, and the parser turns that into the same
action any other strategy produces. A new notation costs a reader and nothing
else.

An action the safety screen refuses is not a format error. The engine returns
the `SECURITY_ERROR` with `REFUSED_ACTIONS_METADATA` set, and does not pass it
to error recovery. Error recovery would replace the reason with "no structured
action format found" and send the format example back to a model whose block was
correct. `commands/RefusedAction` tells the model what was refused and why, and
clears the format count. It ends the run only after refusals in a row pass their
own limit. A reply refused as a whole, by the injection check, has no action in
it and is not reported as one.

A call that arrives in a response field, outside the reply text, is the same
answer. `ToolCalls.textFor` writes any of these back out as text, and each
protocol's reply reader (`ChatCompletionContent`, `AnthropicReply`,
`ConverseReply`, `GeminiReply`) hands that on so the turn does not fail:

- an OpenAI `tool_calls` array;
- an Anthropic `tool_use` block;
- a Bedrock `toolUse` block;
- a Gemini `functionCall` part.

Text is the only thing the parsing engine reads, so this is the seam where a
call in any shape joins the one path.

`ai/parsing/FlagGrammar` never folds a flag into a positional, and
`ActionBlockParser` reads every argument line through it
(`BlockArguments.read`). Every per-command argument parser recognises that
command's own flags before it assigns positionals. It drops an unrecognised `-`
token and does not store it as a path, pattern or query. A value flag also
refuses a value that is itself a flag. Consumption of one would turn a malformed
pair such as `--path -p` into `--path=-p`, which the command's picocli parser
rejects, so a recoverable typo would become a failed action and a wasted turn.
The `--flag=value` form still expresses a value that genuinely begins with `-`.

### Security

`security/CredentialFiles` holds the one credential denylist, and
`SecurityValidator` is the way to ask it. A command that
adds its own rule makes the answer depend on which command you went through.
`commands/ProjectFile` is how a new command asks that rule. It resolves a path
and hands it to `isFileAccessAllowed`, which covers traversal, the project
boundary, system paths and the denylist together.

`read` and `multiread` are the one exception, for dotenv files. They ask
`SecurityValidator.whyReadIsRefused`, and `isReadMasked` lets through a dotenv
file that only the credential rule refuses, including through a link.
`security/EnvironmentFileMask` then hides every value, every plain comment and
every line that is not an assignment. The masked read writes none of the file
to the debug log, and `ReadBeforeEdit` does not count it as a read.

`security/ShellCommandLine` is the one parse of a command line. It takes the
line apart the way a shell would, through quotes, redirections, `$(...)`,
backticks and every separator. It reports three things:

- the programs the line starts;
- the files it redirects into;
- the tokens it could not read, because a variable builds them.

`security/CommandLineScreen`, which `SecurityValidator.screenCommand` asks, is
written against that parse and does not inspect raw characters. A screen of
characters alone would refuse `awk '{print $1}'` for the `$` in its own script,
and would say nothing about why.

`SecurityValidator.CommandScreening` separates three answers besides
"allowed":

- A refusal stands whoever is asked. Only a line with no command or no
  program, and a program sandbox mode does not list, are refused.
- An answer `forThePerson` means only the person may allow the line. A program
  on `DangerousCommands`, a credential file, a protected system path, a
  redirect outside the project, a destructive `git push`, and network access
  while `security.allowRemoteExecution` is off are such answers. When several
  apply to one line, `ScreeningVerdicts.firstDoubt` joins their reasons, so the
  person sees each one.
- An unclear answer means the line cannot be read: a program named by a
  variable, or a `bash -c` whose string is built by expansion. A program on
  `DangerousCommands`' review list, such as `chmod`, is unclear by name. The
  permission mode settles it.

The screen reads every segment of a line before it answers, and a sandbox
refusal in any segment wins over a question. A question whose yes changes
nothing is not asked.

An unclear answer is logged as `SENT FOR REVIEW`, not as `BLOCKED`, and prints
nothing. The decision that follows is logged and printed as its own event.

The parse-time checks in `ai/parsing` follow the same screen.
`ShellLineScreen.screenPrograms` turns a held or unclear verdict into the
warning `Needs approval to run: <reason>`, and `JSONSchemaParser` marks an
action as `SECURITY_RISK` only for an outright refusal. A held line therefore
reaches `CommandGate`, which asks.

`ai/CommandApproval` settles the unclear ones, and the session's permission
mode says who is asked. `security/PermissionModes` holds the mode:

- Until the person chooses, it is `read-only` when `security.readOnlyMode` is
  set, and `security.commandApproval` otherwise.
- `Shift+Tab` (`ShellKeys.Action.CYCLE_PERMISSION_MODE`), `/permissions` and
  `--permissions` choose one for the rest of the process. Nothing saves it.
- `PermissionModes.approval()` is who answers. In `read-only` the
  configuration's approval mode answers the few questions left.
- `ReadOnlyGuard.isEnabled` is `current() == READ_ONLY`, so every write check
  follows the mode.

`auto` is the default and asks the model, in a request of its own. Anything but
`ALLOW:` or `DENY:` as the first thing the model says is read as `DENY`, so a
model that deliberates out loud gives no consent. `CommandConsent.judged` puts a
`DENY` to the person, with the model's reason, and refuses the command only when
nobody can be asked. The model's `DENY` is a reason to ask, because the model
cannot see what the person wants as well as the person can. `ask` asks the user
at the terminal. Inside a worker nobody can be asked, so in `ask` a command
there that needs approval is refused. `allow` asks nobody: `CommandGate` runs an
unclear command and skips the confirmation, and `StandInAnswer` answers a
confirmation yes without a request. `allow` does not reach a question
`forThePerson` marks: `CommandConsent.askOnlyThePerson` asks the person in every
mode, and the model is never asked it. No mode reaches a refusal. `/permissions`
refuses a model through `ModelDispatch.refuseSetupChange`.

The model is also shown the person's last three turns of the session
(`ai/PersonsRequests`, from `SessionStore.recentUserRequests`), so it can
tell work the person asked for from work they did not. Only turns that
`addUserRequest` recorded are shown. What the assistant says a command is for
is labelled as the assistant's claim.

The model is also shown the scripts a command runs, where the line makes them
certain. `security/ProgramFiles.scriptsOf` names them only for a line of this
shape:

```text
[cd DIR &&] STEP [| READER ...] [OPERATOR STEP [| READER ...] ...] [;]
```

- `OPERATOR` is `&&`, `||` or `;`. `ShellCommandLine.operatorAfter` reports
  the operator after each segment.
- A `STEP` runs a script (`PROGRAM [options] SCRIPT [arguments]`), checks one
  with `bash -n`, or is an `echo` with no variable assignment before it.
- Variable assignments may come before `PROGRAM`, as in
  `CHECK_ONLY=true bash reset.sh`, unless one changes what runs: `PATH`, `ENV`,
  `IFS`, `PS4`, the loader's `LD_` and `DYLD_` variables, and every variable
  with an interpreter's prefix, such as `BASH_ENV` and `PYTHONWARNINGS`.
- `PROGRAM` is `python`, `node`, `ruby` or `perl` and `SCRIPT` has one of its
  extensions, as in `python3 tool.py`, or a shell and any file, or the script
  is run by its path. Interpreters that load code named in a configuration
  file, such as `bun`, are not on the list.
- `DIR` is absolute or starts with `./`, and exists. `cd` may only come first,
  followed by `&&`.
- `READER` is `head`, `tail`, `grep`, `wc` or `cat`.
- The scan is quote-aware. Outside quotes the line holds no pattern, brace,
  substitution, `~`, `<`, parenthesis, `#` or `!`, and no `&` except in `&&`
  and `2>&1`. Outside single quotes it holds no backslash or backtick. It holds
  no line break anywhere. The only expansions are `$NAME`, `${NAME}`,
  `${NAME[0]}` and special parameters such as `$?`. None of them may name a
  program, an option before a script, a script, a directory or a redirection.
- No path has a `..` step.
- Each option before the script is on the program's short list of options that
  take no value, load no code and change no directory, such as `python3 -u` and
  `bash -euo pipefail`.
- Every redirection writes, and none writes into any of the line's scripts
  under any name, as a hard link would.
- `PATH` holds only absolute directories.

For any other line the model sees the line alone. A shell line can change a
file before it runs it, or run a different file, in more ways than a reader of
the line can follow, so the list is closed.

`ai/CommandFiles` shows up to four scripts and 40,000 characters, 20,000 at
most from one. It shows a script only when its real path, through any link,
lies inside the project, whatever `security.allowOutsideProject` says. It also
applies the credential and file rules `read` applies, and reads at most what it
shows: 20,000 characters. A file with a NUL byte or a zip archive's end record
is not text, because Python runs a zip archive named `.py` by the
`__main__.py` inside it. The script sits between two lines that carry a random
value for this one request, so it cannot close its own block and address the
model as the tool. Its name is printed with control characters replaced.

In `ask` mode, `CommandApproval.askThePerson` asks inside
`OutputCapture.outsideCapture`. An agent step runs with its output collected so
the model can read it. A question printed into that collection would go into the
step's transcript and never reach the screen, and the gate would answer "no" on
the user's behalf. `WorkerPool.insideWorker` separates "nobody is there" from
"the output is collected".

A model may read the saved setup but not change it. `config`, `models`, `login`,
`copilot`, `prompt`, `ubermode`, `compact`, `theme` and `update` refuse their
subcommands that change it, through `ModelDispatch.refuseSetupChange`.
`CommandGate`, which screens `bash`, ignores a model's `--force`, and so does
`undo`.

`push --force` always asks the user through `CommandApproval.askThePerson`,
never the model, and is refused when nobody can be asked. `GitPushes` marks a
`git push` in a shell line that can discard commits on the remote, and the
screen returns `CommandScreening.forThePerson`. `CommandGate` then asks only the
user, whatever the permission mode and `--force` say.

The same mode governs any other question a model's step addresses to the user,
such as the confirmation of `edit`, `multiedit`, `refactor` or `commit`. In
`auto` mode, `ai/StandInAnswer` puts the question, and what the command showed
with it, to the model in a request of its own. The reply must start with
`ANSWER:`, and a confirmation accepts only yes or no. A failed request, or a
reply in another form, declines. When the model's answer to a yes-or-no
question is not yes and a person can be asked, `StandInAnswer.thePersonDecides`
puts the question to the person with the model's reason, and the person's
answer stands. In `allow` mode a confirmation is answered yes
without a request, and any other question goes to the model as in `auto`. In
`ask` mode such a question reaches nobody, and the command takes its default: a confirmation is answered no, and
`edit`, `multiedit` and `refactor` apply with a note that nobody was asked.

A confirmation asked through `OutputRouter.getConfirmation` from collected
output is answered the same way in `auto` mode, such as the one `write` asks
before it replaces a file. The model sees only the question, so the question
names its subject: `write` names the file and both line counts. A question asked
outside the collection, such as `Run it anyway?` in `ask` mode, still goes to
the user.

What a question is asked on is shown whole. `multiedit` shows a unified diff of
the file before and after its edits, and `edit` and `refactor` show every fenced
block of the change (`commands/ChangePreview`). A cut preview would make the
model in `auto` mode decline good edits it cannot see.

`commands/CommandGate`, for `bash`, and `commands/ActionShellScreen`, for
`ActionRun`, are the two callers of the screen at execution. Both screen the
whole command line and never only its first word. Both read that line with
`BashCommand.read`, so the options of `bash` itself are never mistaken for the
program about to run. When the shell cannot find a
program (exit code 127) and its name is a CadetCoder command, `bash` says to
give it as an action of its own, as for `bash job list`.

`commit -a` checks what it is about to stage for secret-looking and large files
before it stages them. The files are the new and changed ones git reports
(`GitIntegration.pathsStageAllWouldAdd`), so ignored build output is not
checked. A walk of the working tree would warn about files such as those in
`build/classes`, which git never stages.

`commands/FileQuestion` decides a model's file action before it runs, for
both agent paths: `ActionRun` for the chat loop, and
`harness/cadet/CommandEnvironment` for `agent`. When the file rules refuse a
path the action names, the person is asked, with the rule that holds the path
(`SecurityValidator.whyFileIsHeld`, which names every rule that refuses it).
The paths are the one `PathArgument` names, every file a `multiread` reads
with its globs expanded (`MultiReadCommand.filesNamed`), and the directory a
`grep` searches (`GrepCommand.searchRoot`). One question covers every path of
an action. The model is never asked. A path is refused without a question in
these cases:

- Nobody can be asked.
- Sandbox mode would refuse it after a yes.
- The session is in `read-only` mode and the command writes.
- The command reads a path that does not exist. The refusal gives the rule,
  so it does not tell the model whether the file exists.

A command that finds its files while it runs asks then. Every command that
writes a file calls `FileQuestion.decideWrite` in place of
`WritePathPolicy.decide`, so `edit` asks about a file named in the model's
blocks. `ProjectFile.reasonNotToTouch` asks for `diff`, `stat` and `patch`. Both
go through `FileQuestion.allowsReadingDuring` or
`FileQuestion.allowsWritingDuring`, which ask only inside a model's action. A
dry run of `patch` asks nobody.

A yes becomes a grant in `security/FileGrants`. `FileQuestion.Answer.running`
opens a scope for each model action, and a grant ends with the scope it was
given in. A grant outside any scope is refused, so a command the person typed
is never granted anything. `InterruptibleRun` runs an interruptible command on
a thread of its own, so `ThreadHandover` carries the scope there with
`FileGrants.carrying`.

- A granted path passes every file rule in
  `SecurityValidator.isFileAccessAllowed` and `WritePathPolicy.decide`, and
  the credential checks that `read` and `ls` keep of their own.
- A file beneath a granted directory passes the project boundary and the
  protected system locations. The credential rule still applies to it,
  because the person was shown the directory and not the file.
- Sandbox mode's extension rule applies to both.

A path argument that passes `SecurityValidator.isFileAccessAllowed` reaches the
command as written. `ActionRun` does not delete `..` from it or normalize it.
The access check already refuses traversal, so a rewrite would only change which
file is meant, and `.` would normalize to an empty path.

`security/AllowedActions` holds `security.allowedActions`. Both agent paths ask
it, so a narrower list narrows both:

- `ai/parsing/SecurityValidator` for the `chat` loop;
- `harness/cadet/CommandEnvironment.act` for the `agent` harness.

An empty list means no list.

`ai/parsing/SecurityValidator` does not judge a shell line itself. Its
`ShellLineScreen` asks `security/SecurityValidator.screenCommand`, the gate
`bash` runs through, and turns a refusal into a violation that begins
`Shell command refused:`. So
`git rm --cached x` passes here as it passes the gate, and the model is never
told that an ordinary command is forbidden. A line the gate cannot read, such as
a script file, is a warning here, because the approval step at execution asks
about it. A line that reaches the network is only a warning here; the gate holds
it for the person while `security.allowRemoteExecution` is off.

The gate reads every command on a line before it answers, and a refusal anywhere
wins over a command it cannot read. So in `./build.sh && rm -rf work` the gate
refuses the `rm`, and the line does not reach the approval step as a question
about a script.

`ui/CapturedRun.of` redacts credentials from command output. Both agent paths
collect output at that one point, so one rule covers the model, the console
echo, the debug record and a worker's transcript.

`security.requireConfirmation` decides whether a user is asked. It never decides
whether an action is allowed. Violations are the refusal.
`ai/parsing/SecurityValidator.ValidationResult` derives its own validity from
them, so no caller supplies a verdict that contradicts its evidence.

`commands/SkippedConsent` is the one place that says a change was applied with
nobody asked. `edit` and `multiedit` both call it, and it names which of three
circumstances applied:

- an agent step;
- no terminal;
- `ui.interactivePrompts` off.

A refusal in these cases would make both commands unusable for every agent run,
because `asModelDrivenWork` turns prompts off for the duration of a step.
`patch` asks nothing and announces nothing, because its caller wrote out the
change in full and the patch is refused unless the file still matches it.

`CommandRegistry` masks `login` arguments before they are logged
(`SecretRedactor.redactArguments`). `ConfigCommand` redacts secrets from
displayed config. `ApiKeyCredential`, which `login` asks, reads a key through
`OutputRouter.getSecretInput`. In the shell, that puts the
question on the input line through `PromptHandshake.askForSecret`, and
`ShellInputLine` draws one `*` for each typed character. The shell owns the
terminal while it runs, so a read from `System.console()` beside it gets
nothing. Outside the shell, the key comes from `System.console().readPassword`.
With neither, `ApiKeyCredential` refuses to read a key.

### State and configuration

State lives under `~/.cadet/`, the `config/CadetHome` that `Main` is given
(`CadetHome.ofUser()`), and `--base-dir` or the `baseDir` setting moves it. No
state lives under `~/.config/cadet`. Everything under the base directory
resolves through `config.getBaseDir()`, which `Services.baseDir()` hands to the
services that keep files. The one file that cannot is `config.json` itself,
which must be located before it can be read, so `CadetHome.configFile()` names
it.

`--config` names another file, and `Services.openNamed` opens it through
`ConfigStore.openNamed`, which re-points the read and the write together. A load
of a named file with a save to the default one would report a change as saved
into a file the run does not read.

Command-line flags last for the run they are given to. `GlobalOptions` applies
them through `ConfigStore.applyForThisRunOnly`, which compares the configuration
before and after. It records each setting the flags changed in
`config/RunOnlySettings`. `saveConfig` writes those settings back as the file
had them, as long as they still hold the flag's value. So a run with
`--base-dir` under `/tmp` does not move the user's saved state there.

A setting the run changes after the flag, such as `models use` after `--model`,
is saved like any other change. A choice can equal the flag's own value, which
the configuration cannot show. `config set` and `models use` therefore save
through `ConfigStore.saveChoice`, which names the settings chosen.

`util/UserPath` is the single tilde expansion, applied by the path setters of
`Configuration`, by `SettingCorrections`, and by `GlobalOptions` to `--config`
and `--base-dir`, so a path means the same thing whichever route it arrives by.
Java does not expand `~` the way a shell does, so a path built from a raw `~`
string creates a real directory named `~` in the working directory.
`config/APathSettingBeginningWithATildeMeansHomeTest` locks this.

### Changes as text

`util/UnifiedDiff` produces a unified diff from two texts with JGit's histogram
difference, which is the algorithm `git diff` uses. Nothing there needs a
repository.

`patch/PatchParse` reads a unified diff back into `PatchedFile` and
`PatchedHunk`. JGit parses patches too, but its parser wants an object database
and a checkout, and this tool edits directories that are often not repositories.
The line counts in a hunk's `@@` header decide where the hunk ends, and the
marker on each line does not. A removed line that begins `-- ` looks the same as
the `---` that opens the next file.

`patch/PatchApply` places hunks. The line number in a header is a hint:
`patch/HunkSearch` starts there and widens outwards until the expected lines
are found, at most 1,000 lines either side.
Every hunk is located against the original text, and the replacements are
collected as spans, so an earlier hunk that lengthens the file does not move a
later one. A file takes the whole patch or none of it.

`commands/ReadBeforeEdit` refuses a change to a file the session did not read,
for commands a model asked for. `write`, `multiedit`, `patch` and `notebookedit`
all ask it. An edit names the text to replace, and a model that did not read the
file writes that text from memory. The match then fails, and the turn is spent
on an edit that changed nothing. The same guess against `write` succeeds
instead, and replaces contents nobody saw.

A read of a file records it, and so does a write, because a run that just wrote
a file knows what is in it. A file that does not exist yet is not gated, since
its creation is a separate operation. Only model-driven commands are held to the
rule, through `ModelDispatch.isModelDriven`. A user at a terminal has the file
in front of them, and a fresh process read nothing, so the rule would refuse
every one-shot invocation.

The record is process-wide and not per run, because a run has no identity at
that depth and workers share the process. A record that is too generous never
refuses an edit that should be allowed.

`multiedit` reads edit blocks only when `EDIT_START`, `OLD:`, `NEW:`,
`REPLACE_ALL:` and `EDIT_END` each start their own line. `REPLACE_ALL:` may be
left out, which means `false`. A model gives them between `ARGS_BEGIN` and
`ARGS_END`, because an `ARGS:` line and separate tokens lose the line breaks.
Blocks that do not parse, and a model's request in plain words, are refused with
the form to use. No second model interprets them, because a second model sees
nothing of the conversation. The edits are tried on a copy before the preview,
so an edit that cannot apply fails before anybody is asked to approve it.

`commands/UnmatchedEdit` answers an edit whose OLD text is not in the file. It
names how the file differs: line endings, the spacing at the ends of lines, or
neither. It then quotes the file's own lines at the place the edit aimed at,
verbatim, for the reader to copy. A bare `String not found:` with the start of
the searched text tells the reader nothing new, and a model then guesses again.
The place is the line that matches the edit's first line, ignoring indentation.
When no line matches, it is the line closest to that first line, and then a
later line of the edit that the file holds once. A line shorter than 8
characters locates nothing, because it resembles too many others. `edit`'s
SEARCH blocks report a miss through the same class.

`multiedit` reports how many lines it added and removed with
`UnifiedDiff.tally`, the count `diff --stat` prints. A count of lines that differ
at the same position counted every line after an insertion as changed.

`read` shows each line as its number, a bar (`│`) and the line exactly as it is
(`ReadCommand.numberedLine`). The bar marks where the line starts, so a model
does not count the separator as indentation when it copies text into `OLD:`.
`UnmatchedEdit` quotes the file's lines in the same form, because the transcript
indents the failure it is part of.

`patch/PatchKind` says whether a patch adds a file, edits it, or removes it. A
`/dev/null` on either side of the header decides, because that is what
`git diff` writes for a file that does not exist on that side. `PatchCommand`
works out every creation, edit and deletion before it makes any of them, so one
creation that cannot happen stops the edit beside it.

`diff` and `patch` are one interface: what the first prints, the second reads.

## Coding standards

- Java 17 language level. Use no API newer than 17. For example,
  `Thread.threadId()` (JDK 19) fails the build.
- Javadoc on public types and methods. Explain why where behaviour is
  non-obvious.
- Route errors through `FailureReporter`. Route user-facing messages through
  `OutputFormatter` or `ThemedOutputFormatter`. Never swallow an exception
  silently.
- Validate at boundaries, and add explicit argument checks in each command's
  `execute`.
- Reach paths through `commands/ProjectFile` for reads and
  `security/WritePathPolicy` for writes, and never through a raw
  `new File(...)`. Screen shell commands through `commands/CommandGate`. All
  three rest on `security/SecurityValidator`.
- A class is given what it uses through its constructor. `Main` builds the
  run's `Services` and `CommandFactory`, and they construct everything else; no
  class looks up a shared instance or receives `Services` itself. A test builds
  the same graph with `testing/TestServices`.
- Production code is held to the design rules in `pmd/guidelines.xml`: methods
  of at most about 25 lines, cyclomatic complexity of at most 10, at most four
  parameters, no boolean flag parameters, `Optional` only as a return value, no
  class named `Manager`, `Helper`, `Util`, `Utils` or `Processor`, no mutable
  static state, no `@SuppressWarnings`, no `System.out.println`, and the
  error-handling rules. `mvn verify` runs the PMD `check` goal and fails on any
  violation. Tests are not checked.
- An exemption is an entry in the rule's `violationSuppressXPath` in
  `pmd/guidelines.xml`, never an annotation in the source. Each entry names the
  class and method it covers and is preceded by a comment that says why, as
  `<!-- Main#call: the process's last boundary: ... -->`. Exempt only a real
  boundary, such as the broad catch of a thread's entry point.
- Packages depend on each other in one direction. `PackagesHaveNoCyclesTest`
  reads the compiled classes with `jdeps` and fails on a cycle between packages
  and on any package that depends on the root package, which holds the
  composition root. A class that needs something from a package above it
  declares the interface it needs, and the composition root hands it an
  implementation. `harness/loop/RunSignals` and
  `commands/CommandRegistryFactory` are such interfaces.
- Two pieces of state stay process-wide, because they are devices every class
  writes to, the way it writes to `System.out`: `logging/LoggingConfiguration`
  (the settings the loggers read and the console they echo to) and
  `ui/ConfiguredUi` (the interface settings, the themes, and who answers a
  confirmation in the person's place). `Main` hands each piece over once, at
  start-up, through the one method that sets it, and `reset` puts it back.
  `DebugLogger`, `SessionLogger`, `LogFileWriter` and `OutputRouter` are the
  process's log files and console, and `util/InterruptSignal` is the process's
  F2. Add no other process-wide state.
- Read the time from the `Clock` a class is given, never from the machine, so a
  test can set it. Measure elapsed time on the given `util/Ticker`, because a
  clock can be set back. `Surroundings.ofThisMachine()` is where a run takes
  the machine's clock and `System::nanoTime`.
- Reach the network only through a port a test can replace:
  `build/ReleaseSource` for the update check, `commands/WebSearchSource` for
  `websearch`, and `net/BackendLink` (an `HttpClient` and a `Clock`) for a
  model's provider. `BackendSettings.Builder.transport` hands a backend its
  client.

## Important files

@include src/main/java/com/eonmux/cadetcoder/Main.java
@include src/main/java/com/eonmux/cadetcoder/Services.java
@include src/main/java/com/eonmux/cadetcoder/CommandFactory.java
@include src/main/java/com/eonmux/cadetcoder/commands/CommandRegistry.java
@include README.md

## Development rules

- A new command takes these steps:
  1. Write the class in `commands/` and make it
     `implements CommandRegistry.Command`, or
     `CommandRegistry.InterruptibleCommand` when F2 should stop it.
  2. Annotate it with picocli's `@Command(name = ..., description = ...)`. The
     name, in lower case, is the registry key, and the description is the one
     `help` shows; do not also write a `getDescription()`. Add
     `Callable<Integer>` plus `@Parameters` and `@Option` bindings only if it
     needs picocli parsing.
  3. Give it a constructor that takes what it uses: a service from `Services`,
     a settings bundle such as `TaskSettings` or `ConversationSettings`, or the
     `CommandRegistry` when it dispatches other commands.
  4. Construct it in `CommandFactory`, in the method of the group it belongs
     to, such as `findingThings()` or `git()`. A command not constructed there
     does not exist.
  5. Add its name to that group in `commands/HelpContent`.
  6. Write a `getUsage()` that names the command and lists every option it
     accepts.
  7. Advertise it to the model in `CommandCatalog`, or withhold it (see the
     next rule).

  `HelpCommandGroupingTest` fails a command without the annotation, with a
  name that differs from its registry key, without a description or usage, or
  without a group. `ui/CommandUsageTest` fails an option missing from the usage.
- Advertise every command to the model in `CommandCatalog`, or record it as
  human-only in `CommandCatalogCoverageTest.WITHHELD` with the reason. The build
  fails when a command does neither. Whether the agent can call a command is a
  decision, and the default must not be "nobody noticed". A command absent from
  both does not exist as far as the model knows.
- Keep a command's state in its instance and nothing static. `CommandFactory`
  builds new instances for each registry, so the shell, a script, a one-shot
  command line and each worker run commands of their own.
- Anything that writes to the project asks `security/ReadOnlyGuard` first and
  validates its path with `security/WritePathPolicy`.
- A flag that means "the user already said yes", such as `--force`, counts only
  when the user typed it. `ModelDispatch.forceCounts()` is false while a model's
  action runs; `CommandGate` and `undo` both ask it and ignore the flag then.
  Without it, a model that writes `-f` would answer the confirmation on the
  user's behalf.
- Screen any shell command with `commands/CommandGate`, which holds both the
  screen and the confirmation. A second copy of either gives one way to run a
  command a weaker check than the other.
- A process that outlives the step which started it belongs to `JobRegistry`.
  Started outside it, nothing tells the model it runs, nothing collects its
  output, and nothing stops it when the session ends.
- Never capture output by replacement of `System.out`. It is process-global, and
  `WorkerPool` runs up to eight agent loops at once. A save-and-restore pair
  leaves one worker to restore another's buffer and the terminal silent for the
  rest of the session. Use `ui/CapturedRun`, which collects through the
  per-thread `OutputCapture`.
- Walk the project with `util/ProjectTreeWalk.isPruned(startPath, dir)`.
  Hand-written pruning that tests `dirName.startsWith(".")` prunes the start
  directory, because `Paths.get(".").getFileName()` is `"."`. The walk then
  visits nothing and reports "not found" for every input.
- Give every settable configuration property a case in `config/ConfigOverrides`.
  A section that cannot apply a property must throw and must not fall out of its
  switch, or `cadet config` reports success over a value it discarded.
  `EverySettingIsSettableTest` drives this off the setters by reflection, so it
  covers a new property automatically.
- Put a removed setting into `config/RetiredSettings` with the reason.
  CadetCoder then tells the user the line is ignored and can be deleted, and
  does not silently read nothing.
- The section getters of `Configuration` never return null, because the setters
  substitute defaults. The file is user-edited, and a JSON `null` would
  otherwise reach every consumer as a `NullPointerException`. Read a section
  directly; do not add null checks at the call site.
- Both agentic loops parse `ACTION_START` blocks with
  `ai/parsing/ActionBlockParser`. It is the only parser that understands
  `ARGS_BEGIN` and `ARGS_END` and the per-command argument mapping, so a second
  hand-rolled scan silently loses every multi-line payload.
  `AgentPromptContractTest` and `ChatPromptContractTest` hold each prompt's own
  examples to what its parser accepts. The recovery path obeys the same rule:
  `ReplyRecovery` reads a recovered block's arguments through
  `ActionBlockParser.argumentsIn`.
- Words written after the verb on the `COMMAND:` line are put in front of the
  arguments, unless the arguments already begin with them. So
  `COMMAND: job start` above arguments that begin with `start` does not run
  `start` as a job.
- A reply in one of the tool-call notations is read, never taught. The prompt
  still asks for the `ACTION_START` block, and a reply that carries both is read
  as the block. Put support for a notation in `ai/parsing/toolcalls` as a
  `ToolCallSyntax`, and never add a second place that maps a name to a command.
- `CommandRegistry.getCommands()` is a read-only view. Register and unregister
  through the methods of those names. A handout of the live map would let a
  caller that means to read add or drop a command for everyone who dispatches
through that registry.

## Testing

- The suite uses JUnit 4 (through the JUnit Vintage engine) and JUnit 5, with
  AssertJ and Mockito. Run it with `mvn test`, and the whole build, with PMD
  and the coverage floor, with `mvn verify`.
- The suite needs no network. Run it in a network namespace of its own to prove
  that:

  ```bash
  unshare -rn sh -c 'ip link set lo up && MAVEN_OPTS="-Duser.home=$HOME" mvn -o -q -Dmaven.repo.local="$HOME/.m2/repository" verify'
  ```

  `unshare -rn` maps the user to root, so Java would read `/root` as the home
  directory and Maven would not find its repository; the two settings point it
  back at the real ones. A new namespace starts with the loopback interface
  down, and the tests that serve HTTP on `localhost` need it up.
- Surefire (in `pom.xml`) runs the suite as follows:
  - test classes run in alphabetical order;
  - all classes share one reused fork;
  - the fork times out after 180 seconds;
  - test output goes to files (`redirectTestOutputToFile`);
  - `user.home` is set to `target/test-home`, so tests never touch the real
    `~/.cadet`.
- Build what a test needs with `testing/TestServices`. `TestServices.create()`
  wires services and commands the way `Main` does, over a new configuration
  directory under the test home, with the shipped model catalog in it so no
  test asks models.dev. `registry()` and `command(Class)` give the commands,
  and `answeredBy(ModelChoice)` stands a fake in for the provider.
- Hand a test its time and its network through `Surroundings`.
  `testing/TestSurroundings.offline()` reaches no release and no search service;
  `at(clock)`, `searchingWith(search)` and `releasing(releases, clock)` give the
  test what it is about. `testing/TestClock` and `testing/ManualTicker` stand
  still, or move by a fixed step on every reading, and otherwise move only when
  the test advances them, so a test about an expiry or a timeout waits for
  nothing. `TestServices.at(clock)` and
  `TestServices.create(surroundings)` build services over them. A backend under
  test is given `new BackendLink(client, TestClock.standing())` with a client
  aimed at a server the test runs on `localhost`.
- `testing/FreshProcessState` runs before every top-level test class, JUnit 4
  classes included, and puts the process-wide logging and console state back as
  it is before start-up (`LoggingConfiguration.reset`, `ConfiguredUi.reset`). It
  is registered in
  `src/test/resources/META-INF/services/org.junit.platform.launcher.TestExecutionListener`.
- Anything else process-wide that a test changes must be saved in `@Before` and
  put back in `@After`, because all classes share one fork. That covers
  `user.home`, `user.dir` and `System.out`. Restore the saved value; never
  reconstruct it. A rebuilt value that differs sends the config tree of every
  later class somewhere the application never reads.
- Run the suite from a git checkout. `GitIntegrationTest` resolves a repository
  from the working directory and errors with `RepositoryNotFound` otherwise.
- Command tests assert on captured output through `TestOutputCapture`, and never
  only on "did not throw".
- Tests wait for conditions and never for fixed durations. `testing/Await` polls
  until the thing waited for is true. A fixed `Thread.sleep` is too long,
  because every run pays it even when the work took a millisecond. It is also
  too short on a loaded machine, and the test then fails for a reason unrelated
  to the code. Where a test asserts that something does not happen there is no
  condition to poll, so `Await.settle()` gives a short bounded pause and says
  why.
- A test whose subject is "does not block forever" carries `@Test(timeout=…)`.
  Without it, a stall test hangs and does not fail, which reports nothing while
  it stops everything.
- Test a guard apart from the action it guards. `strayPositionals` is separate
  from `execute` on both destructive commands. The only way to assert that a
  valid invocation passes the guard is to let it proceed, and that would discard
  a working tree or push to the tracked remote.
- A test that gives files distinct content must also give them distinct
  timestamps when it asserts on a time-ordered listing. Files created in a loop
  share an mtime.
- A test of a TUI region draws it. `Frame.forTesting(Buffer.empty(rect))` gives
  a frame backed by an in-memory buffer, and a read of
  `buffer.get(x, y).symbol()` says what landed on which row. Never construct
  `InteractiveShell` to reach a region, because its constructor takes over the
  process's output routing.
- Each region draws through a collaborator that takes a frame:
  `ShellConsoleRenderer`, `ShellInputLine`, `ShellHeaderBar`, `ShellStatusBar`
  and `ShellHelp`. Every decision behind one is a pure function of values:
  `ShellKeys`, `ShellPointer`, `ShellActivityLine`, `ShellWelcome` and
  `ShellWidgets`.
- `mvn verify` enforces a JaCoCo floor of 80% of lines and 67% of branches over
  the whole project. Raise it as coverage improves. Never lower it to make a
  build pass.

## Notes for the AI assistant

- The language level is JDK 17. The jar runs on 17 and newer. The shade plugin
  sets `Multi-Release: true`, so Lucene's memory-segment index provider is found
  on JDK 19 and newer.
- Run a command against the built jar before you document it or rely on it.
- Pass command arguments as separate argv entries. A single quoted string
  without a leading `/` goes to `chat`. With a leading `/`, as in `"/ls src"`,
  it is a whole command line (`InputRouter.route`).
