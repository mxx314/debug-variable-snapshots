package dev.codex.debugsnapshot.capture;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.xdebugger.frame.XCompositeNode;
import com.intellij.xdebugger.frame.XFullValueEvaluator;
import com.intellij.xdebugger.frame.XStackFrame;
import com.intellij.xdebugger.frame.XValue;
import com.intellij.xdebugger.frame.XValueChildrenList;
import com.intellij.xdebugger.frame.XValueContainer;
import com.intellij.xdebugger.frame.XValueNode;
import com.intellij.xdebugger.frame.XValuePlace;
import com.intellij.xdebugger.frame.XDebuggerTreeNodeHyperlink;
import com.intellij.xdebugger.frame.presentation.XValuePresentation;
import dev.codex.debugsnapshot.model.DebugVariable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

public final class FrameVariableCollector {
    private static final Logger LOG = Logger.getInstance(FrameVariableCollector.class);

    public CompletableFuture<VariableCollectionResult> collect(@NotNull XStackFrame frame,
                                                               int maxVariables,
                                                               int maxValueLength,
                                                               int maxDepth,
                                                               boolean blacklistEnabled,
                                                               @Nullable String excludedVariables,
                                                               boolean whitelistEnabled,
                                                               @Nullable String includedVariables) {
        CollectionState state = new CollectionState(
                Math.max(1, maxVariables),
                Math.max(1, maxValueLength),
                Math.max(0, maxDepth),
                blacklistEnabled,
                new VariablePatternMatcher(excludedVariables),
                whitelistEnabled,
                new VariablePatternMatcher(includedVariables)
        );

        return collectChildren(frame, -1, "", false, state)
                .thenApply(variables -> new VariableCollectionResult(variables, state.warnings()));
    }

    private static @NotNull CompletableFuture<List<DebugVariable>> collectChildren(@NotNull XValueContainer container,
                                                                                   int parentDepth,
                                                                                   @NotNull String parentPath,
                                                                                   boolean parentIncludedByWhitelist,
                                                                                   @NotNull CollectionState state) {
        ChildrenCompositeNode node = new ChildrenCompositeNode(parentDepth, parentPath, parentIncludedByWhitelist, state);

        ApplicationManager.getApplication().invokeLater(() -> {
            if (node.isObsolete()) {
                return;
            }
            try {
                container.computeChildren(node);
            } catch (Throwable t) {
                node.completeExceptionally(t);
            }
        }, ModalityState.any());

        return node.future().thenCompose(children -> {
            List<CompletableFuture<IndexedVariable>> futures = new ArrayList<>();
            for (ChildValue child : children) {
                futures.add(collectValue(child, state)
                        .thenApply(variable -> new IndexedVariable(child.index(), variable)));
            }

            return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .thenApply(ignored -> futures.stream()
                            .map(CompletableFuture::join)
                            .sorted(Comparator.comparingInt(IndexedVariable::index))
                            .map(IndexedVariable::variable)
                            .toList());
        });
    }

    private static @NotNull CompletableFuture<DebugVariable> collectValue(@NotNull ChildValue child,
                                                                          @NotNull CollectionState state) {
        return computePresentation(child, state.maxValueLength())
                .thenCompose(variable -> {
                    if (!variable.hasChildren) {
                        return CompletableFuture.completedFuture(variable);
                    }

                    if (child.depth() >= state.maxDepth()) {
                        variable.childrenTruncated = true;
                        state.addDepthWarningOnce();
                        return CompletableFuture.completedFuture(variable);
                    }

                    return collectChildren(child.value(), child.depth(), child.path(), child.includedByWhitelist(), state)
                            .handle((children, error) -> {
                                if (error != null) {
                                    variable.childrenTruncated = true;
                                    state.addWarning("Failed to expand " + child.path() + ": " + safeMessage(error));
                                } else {
                                    variable.children = children;
                                }
                                return variable;
                            });
                });
    }

    private static @NotNull CompletableFuture<DebugVariable> computePresentation(@NotNull ChildValue child,
                                                                                 int maxValueLength) {
        CompletableFuture<DebugVariable> future = new CompletableFuture<>();
        PresentationValueNode node = new PresentationValueNode(child.name(), maxValueLength, future);

        ApplicationManager.getApplication().invokeLater(() -> {
            if (future.isDone()) {
                return;
            }
            try {
                child.value().computePresentation(node, XValuePlace.TREE);
            } catch (Throwable t) {
                LOG.warn("Failed to compute value presentation for " + child.path(), t);
                node.completeWithError(t);
            }
        }, ModalityState.any());

        return future;
    }

    private record ChildValue(int index,
                              @NotNull String name,
                              @NotNull String path,
                              int depth,
                              boolean includedByWhitelist,
                              @NotNull XValue value) {
    }

    private record IndexedVariable(int index, DebugVariable variable) {
    }

    private static final class ChildrenCompositeNode implements XCompositeNode {
        private final int parentDepth;
        private final String parentPath;
        private final boolean parentIncludedByWhitelist;
        private final CollectionState state;
        private final CompletableFuture<List<ChildValue>> future = new CompletableFuture<>();
        private final List<ChildValue> children = new ArrayList<>();
        private int nextIndex;

        private ChildrenCompositeNode(int parentDepth,
                                      @NotNull String parentPath,
                                      boolean parentIncludedByWhitelist,
                                      @NotNull CollectionState state) {
            this.parentDepth = parentDepth;
            this.parentPath = parentPath;
            this.parentIncludedByWhitelist = parentIncludedByWhitelist;
            this.state = state;
        }

        private @NotNull CompletableFuture<List<ChildValue>> future() {
            return future;
        }

        @Override
        public synchronized void addChildren(@NotNull XValueChildrenList children, boolean last) {
            if (future.isDone()) {
                return;
            }

            int childDepth = parentDepth + 1;
            for (int i = 0; i < children.size(); i++) {
                String name = children.getName(i);
                String path = parentPath.isEmpty() ? name : parentPath + "." + name;
                if (state.isBlacklisted(name, path)) {
                    continue;
                }
                WhitelistDecision whitelistDecision = state.whitelistDecision(parentIncludedByWhitelist, name, path);
                if (!whitelistDecision.capture()) {
                    continue;
                }
                if (!state.tryAcquireVariable()) {
                    state.addLimitWarningOnce();
                    continue;
                }
                this.children.add(new ChildValue(
                        nextIndex++,
                        name,
                        path,
                        childDepth,
                        whitelistDecision.includeSubtree(),
                        children.getValue(i)
                ));
            }

            if (last) {
                future.complete(List.copyOf(this.children));
            }
        }

        @Override
        public synchronized void tooManyChildren(int remaining) {
            state.addWarning("Debugger reported too many child variables under " + ownerName() + "; remaining=" + remaining + ".");
            future.complete(List.copyOf(children));
        }

        @Override
        public synchronized void tooManyChildren(int remaining, @NotNull Runnable addNextChildren) {
            tooManyChildren(remaining);
        }

        @Override
        public void setAlreadySorted(boolean alreadySorted) {
        }

        @Override
        public synchronized void setErrorMessage(@NotNull String errorMessage) {
            state.addWarning(ownerName() + ": " + errorMessage);
            future.complete(List.copyOf(children));
        }

        @Override
        public synchronized void setErrorMessage(@NotNull String errorMessage,
                                                 @Nullable XDebuggerTreeNodeHyperlink link) {
            setErrorMessage(errorMessage);
        }

        @Override
        public synchronized void setMessage(@NotNull String message,
                                            @Nullable Icon icon,
                                            @NotNull SimpleTextAttributes attributes,
                                            @Nullable XDebuggerTreeNodeHyperlink link) {
            state.addWarning(ownerName() + ": " + message);
            future.complete(List.copyOf(children));
        }

        @Override
        public boolean isObsolete() {
            return future.isDone();
        }

        private void completeExceptionally(@NotNull Throwable error) {
            future.completeExceptionally(error);
        }

        private @NotNull String ownerName() {
            return parentPath.isEmpty() ? "<frame>" : parentPath;
        }
    }

    private static final class PresentationValueNode implements XValueNode {
        private final String name;
        private final int maxValueLength;
        private final CompletableFuture<DebugVariable> future;
        private boolean hasFullValue;

        private PresentationValueNode(@NotNull String name,
                                      int maxValueLength,
                                      @NotNull CompletableFuture<DebugVariable> future) {
            this.name = name;
            this.maxValueLength = maxValueLength;
            this.future = future;
        }

        @Override
        public synchronized void setPresentation(@Nullable Icon icon,
                                                 @Nullable String type,
                                                 @NotNull String value,
                                                 boolean hasChildren) {
            complete(type, value, hasChildren);
        }

        @Override
        public synchronized void setPresentation(@Nullable Icon icon,
                                                 @NotNull XValuePresentation presentation,
                                                 boolean hasChildren) {
            StringBuilder rendered = new StringBuilder();
            presentation.renderValue(new SnapshotValueTextRenderer(rendered, maxValueLength));
            complete(presentation.getType(), rendered.toString(), hasChildren);
        }

        @Override
        public synchronized void setFullValueEvaluator(@NotNull XFullValueEvaluator fullValueEvaluator) {
            hasFullValue = true;
        }

        @Override
        public boolean isObsolete() {
            return future.isDone();
        }

        private void complete(@Nullable String type, @NotNull String value, boolean hasChildren) {
            if (future.isDone()) {
                return;
            }

            TrimmedValue trimmed = trim(value, maxValueLength);
            DebugVariable variable = new DebugVariable();
            variable.name = name;
            variable.type = type;
            variable.value = trimmed.value();
            variable.hasChildren = hasChildren;
            variable.truncated = trimmed.truncated() || hasFullValue;
            future.complete(variable);
        }

        private void completeWithError(@NotNull Throwable error) {
            complete(null, "<error: " + safeMessage(error) + ">", false);
        }
    }

    private static final class CollectionState {
        private final int maxVariables;
        private final int maxValueLength;
        private final int maxDepth;
        private final boolean blacklistEnabled;
        private final VariablePatternMatcher blacklistMatcher;
        private final boolean whitelistEnabled;
        private final VariablePatternMatcher whitelistMatcher;
        private final AtomicInteger variableCount = new AtomicInteger();
        private final AtomicBoolean limitWarningAdded = new AtomicBoolean();
        private final AtomicBoolean depthWarningAdded = new AtomicBoolean();
        private final List<String> warnings = new ArrayList<>();

        private CollectionState(int maxVariables,
                                int maxValueLength,
                                int maxDepth,
                                boolean blacklistEnabled,
                                @NotNull VariablePatternMatcher blacklistMatcher,
                                boolean whitelistEnabled,
                                @NotNull VariablePatternMatcher whitelistMatcher) {
            this.maxVariables = maxVariables;
            this.maxValueLength = maxValueLength;
            this.maxDepth = maxDepth;
            this.blacklistEnabled = blacklistEnabled;
            this.blacklistMatcher = blacklistMatcher;
            this.whitelistEnabled = whitelistEnabled;
            this.whitelistMatcher = whitelistMatcher;
        }

        private int maxValueLength() {
            return maxValueLength;
        }

        private int maxDepth() {
            return maxDepth;
        }

        private boolean isBlacklisted(@NotNull String name, @NotNull String path) {
            return blacklistEnabled && blacklistMatcher.matches(name, path);
        }

        private @NotNull WhitelistDecision whitelistDecision(boolean parentIncludedByWhitelist,
                                                            @NotNull String name,
                                                            @NotNull String path) {
            if (!whitelistEnabled) {
                return WhitelistDecision.captureSubtree();
            }
            if (parentIncludedByWhitelist || whitelistMatcher.matches(name, path)) {
                return WhitelistDecision.captureSubtree();
            }
            if (whitelistMatcher.hasDescendant(path)) {
                return WhitelistDecision.captureBridge();
            }
            return WhitelistDecision.skip();
        }

        private boolean tryAcquireVariable() {
            while (true) {
                int current = variableCount.get();
                if (current >= maxVariables) {
                    return false;
                }
                if (variableCount.compareAndSet(current, current + 1)) {
                    return true;
                }
            }
        }

        private void addWarning(@NotNull String warning) {
            synchronized (warnings) {
                warnings.add(warning);
            }
        }

        private void addLimitWarningOnce() {
            if (limitWarningAdded.compareAndSet(false, true)) {
                addWarning("Variable node limit reached; increase maxVariables to capture more nested fields.");
            }
        }

        private void addDepthWarningOnce() {
            if (depthWarningAdded.compareAndSet(false, true)) {
                addWarning("Recursive depth limit reached; increase maxDepth to capture deeper fields.");
            }
        }

        private @NotNull List<String> warnings() {
            synchronized (warnings) {
                return List.copyOf(warnings);
            }
        }
    }

    private record WhitelistDecision(boolean capture, boolean includeSubtree) {
        private static @NotNull WhitelistDecision captureSubtree() {
            return new WhitelistDecision(true, true);
        }

        private static @NotNull WhitelistDecision captureBridge() {
            return new WhitelistDecision(true, false);
        }

        private static @NotNull WhitelistDecision skip() {
            return new WhitelistDecision(false, false);
        }
    }

    private static final class VariablePatternMatcher {
        private final List<Pattern> patterns;
        private final List<String> rawTokens;

        private VariablePatternMatcher(@Nullable String rawPatterns) {
            this.rawTokens = parseTokens(rawPatterns);
            this.patterns = rawTokens.stream()
                    .map(VariablePatternMatcher::wildcardToRegex)
                    .map(Pattern::compile)
                    .toList();
        }

        private boolean matches(@NotNull String name, @NotNull String path) {
            for (Pattern pattern : patterns) {
                if (pattern.matcher(name).matches() || pattern.matcher(path).matches()) {
                    return true;
                }
            }
            return false;
        }

        private boolean hasDescendant(@NotNull String path) {
            for (String rawToken : rawTokens) {
                if (!containsWildcard(rawToken) && rawToken.startsWith(path + ".")) {
                    return true;
                }
                int wildcard = firstWildcardIndex(rawToken);
                if (wildcard > 0) {
                    String prefix = rawToken.substring(0, wildcard);
                    int lastDot = prefix.lastIndexOf('.');
                    if (lastDot > 0 && prefix.substring(0, lastDot).startsWith(path)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static @NotNull List<String> parseTokens(@Nullable String rawPatterns) {
            if (rawPatterns == null || rawPatterns.isBlank()) {
                return List.of();
            }

            Set<String> tokens = new LinkedHashSet<>();
            for (String token : rawPatterns.split("[,;\\r\\n]+")) {
                String trimmed = token.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    tokens.add(trimmed);
                }
            }

            return List.copyOf(tokens);
        }

        private static @NotNull String wildcardToRegex(@NotNull String wildcard) {
            StringBuilder regex = new StringBuilder("^");
            for (int i = 0; i < wildcard.length(); i++) {
                char ch = wildcard.charAt(i);
                switch (ch) {
                    case '*':
                        regex.append(".*");
                        break;
                    case '?':
                        regex.append('.');
                        break;
                    case '\\':
                        regex.append("\\\\");
                        break;
                    case '.':
                    case '(':
                    case ')':
                    case '[':
                    case ']':
                    case '{':
                    case '}':
                    case '+':
                    case '^':
                    case '$':
                    case '|':
                        regex.append('\\').append(ch);
                        break;
                    default:
                        regex.append(ch);
                        break;
                }
            }
            return regex.append('$').toString();
        }

        private static boolean containsWildcard(@NotNull String token) {
            return firstWildcardIndex(token) >= 0;
        }

        private static int firstWildcardIndex(@NotNull String token) {
            int star = token.indexOf('*');
            int question = token.indexOf('?');
            if (star < 0) {
                return question;
            }
            if (question < 0) {
                return star;
            }
            return Math.min(star, question);
        }
    }

    private record TrimmedValue(String value, boolean truncated) {
    }

    private static @NotNull TrimmedValue trim(@NotNull String value, int maxLength) {
        if (value.length() <= maxLength) {
            return new TrimmedValue(value, false);
        }
        return new TrimmedValue(value.substring(0, maxLength) + "...", true);
    }

    private static @NotNull String safeMessage(@NotNull Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message != null ? message : current.getClass().getSimpleName();
    }

    private static final class SnapshotValueTextRenderer implements XValuePresentation.XValueTextRenderer {
        private final StringBuilder builder;
        private final int maxValueLength;

        private SnapshotValueTextRenderer(@NotNull StringBuilder builder, int maxValueLength) {
            this.builder = builder;
            this.maxValueLength = maxValueLength;
        }

        @Override
        public void renderValue(@NotNull String value) {
            builder.append(value);
        }

        @Override
        public void renderStringValue(@NotNull String value) {
            builder.append('"').append(value).append('"');
        }

        @Override
        public void renderNumericValue(@NotNull String value) {
            builder.append(value);
        }

        @Override
        public void renderKeywordValue(@NotNull String value) {
            builder.append(value);
        }

        @Override
        public void renderValue(@NotNull String value, @NotNull com.intellij.openapi.editor.colors.TextAttributesKey key) {
            builder.append(value);
        }

        @Override
        public void renderStringValue(@NotNull String value,
                                      @Nullable String additionalSpecialCharsToHighlight,
                                      int maxLength) {
            int limit = maxLength > 0 ? Math.min(maxLength, maxValueLength) : maxValueLength;
            builder.append('"').append(trim(value, limit).value()).append('"');
        }

        @Override
        public void renderComment(@NotNull String comment) {
            builder.append(comment);
        }

        @Override
        public void renderSpecialSymbol(@NotNull String symbol) {
            builder.append(symbol);
        }

        @Override
        public void renderError(@NotNull String error) {
            builder.append(error);
        }
    }
}
