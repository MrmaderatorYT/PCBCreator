package com.ccs.pcbcreator.core;

import java.util.*;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;

/**
 * Transactional editor with isolated snapshots and bounded undo/redo history.
 * Retention reserves the current state's size inside a conservative 32 MiB budget,
 * so moving between past/current/future cannot grow retained memory. A document
 * larger than the budget remains editable with history cleared. Content equality
 * is structural and exact; edits do not encode JSON merely to detect a no-op.
 */
public final class EditorSession {
 static final int LIMIT=100;
 static final long HISTORY_BUDGET_BYTES=32L*1024*1024;
 private static final long HISTORY_OVERHEAD_BYTES=4096;
 private final Deque<State> past=new ArrayDeque<>(),future=new ArrayDeque<>();
 private State current;private long nextToken=1,savedToken,historyBytes;
 private final Object persistenceOwner=new Object();
 private static final class State{final Project project;final long token;final String label;final long bytes;State(Project p,long token,String label){project=p;this.token=token;this.label=label;bytes=64+ProjectContent.estimatedHeapBytes(p)+ProjectContent.stringBytes(label);}}
 public EditorSession(Project project){ProjectValidator.validate(project);Project p=project.copy();Connectivity.rebuild(p);ProjectValidator.validate(p);requirePersistable(p);current=new State(p,0,"");}
 /** A detached snapshot: holding or mutating it never bypasses a transaction. Cache it for a frame. */
 public synchronized Project project(){return current.project.copy();}
 /** Only commits after the edit and both structural validation and connectivity rebuild succeed. */
 public synchronized void edit(String label,Consumer<Project> mutation){Objects.requireNonNull(mutation,"mutation");Project candidate=current.project.copy();mutation.accept(candidate);ProjectValidator.validate(candidate);Connectivity.rebuild(candidate);ProjectValidator.validate(candidate);if(ProjectContent.same(candidate,current.project))return;candidate.modified=current.project.modified==Long.MAX_VALUE?Long.MAX_VALUE:Math.max(System.currentTimeMillis(),current.project.modified+1);requirePersistable(candidate);String title=label==null||label.trim().isEmpty()?"Edit":label.trim();State committed=new State(candidate.copy(),nextToken,title);for(State state:future)historyBytes-=state.bytes;future.clear();past.addLast(current);historyBytes+=current.bytes;current=committed;nextToken++;while(!past.isEmpty()&&(past.size()+future.size()>LIMIT||estimatedRetainedBytes()>HISTORY_BUDGET_BYTES))historyBytes-=past.removeFirst().bytes;}
 public synchronized boolean undo(){if(past.isEmpty())return false;future.addLast(current);historyBytes+=current.bytes;current=past.removeLast();historyBytes-=current.bytes;return true;}
 public synchronized boolean redo(){if(future.isEmpty())return false;past.addLast(current);historyBytes+=current.bytes;current=future.removeLast();historyBytes-=current.bytes;return true;}
 public synchronized boolean canUndo(){return !past.isEmpty();}
 public synchronized boolean canRedo(){return !future.isEmpty();}
 public synchronized boolean isDirty(){return current.token!=savedToken;}
 public synchronized void markSaved(){savedToken=current.token;}
 /** Immutable state handle for a bounded storage queue; it does not retain editor history. */
 public static final class SavePoint {
  private final WeakReference<EditorSession> editor;private final Object owner;private final Project snapshot;private final long token,bytes;
  private SavePoint(EditorSession editor,State state){this.editor=new WeakReference<>(editor);owner=editor.persistenceOwner;snapshot=state.project;token=state.token;bytes=state.bytes-ProjectContent.stringBytes(state.label)+96;}
  public Object ownerIdentity(){return owner;}
  public String documentId(){return snapshot.id;}
  public long estimatedBytes(){return bytes;}
  /** A storage writer gets its own copy and cannot mutate the captured or current state. */
  public Project project(){return snapshot.copy();}
  /** Mark exactly the committed state, so a later edit or undo cannot be marked accidentally. */
  public void committed(){EditorSession target=editor.get();if(target!=null)target.markSaved(this);}
  public boolean belongsTo(EditorSession target){return target!=null&&owner==target.persistenceOwner;}
 }
 public synchronized SavePoint checkpoint(){return new SavePoint(this,current);}
 private synchronized void markSaved(SavePoint point){if(point.owner!=persistenceOwner)throw new IllegalArgumentException("Foreign save point");savedToken=point.token;}
 public synchronized String undoLabel(){return canUndo()?current.label:"";}
 /** Package-visible deterministic counters for memory-budget regression tests and benchmarks. */
 synchronized long estimatedHistoryBytes(){return historyBytes+HISTORY_OVERHEAD_BYTES;}
 /** Conservative byte estimate including the current snapshot, history and container allowance. */
 public synchronized long estimatedRetainedBytes(){return historyBytes+current.bytes+HISTORY_OVERHEAD_BYTES;}
 /** Total retained past and future snapshots; the current snapshot is not counted. */
 public synchronized int historySize(){return past.size()+future.size();}
 /** Common edits avoid encoding; only a potentially large document needs one exact size check. */
 private static void requirePersistable(Project p){if(ProjectContent.serializedUpperBoundBytes(p)>ProjectContent.MAX_SERIALIZED_BYTES)ProjectCodec.encode(p);}
}
