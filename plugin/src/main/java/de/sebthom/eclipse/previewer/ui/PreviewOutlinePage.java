/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jface.viewers.IElementComparer;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.SelectionChangedEvent;
import org.eclipse.jface.viewers.TreePath;
import org.eclipse.jface.viewers.TreeSelection;
import org.eclipse.jface.viewers.Viewer;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.ui.views.contentoutline.ContentOutlinePage;

import de.sebthom.eclipse.previewer.api.OutlineEntry;

/**
 * Outline page of the {@link PreviewEditor} that shows the {@link OutlineEntry} tree of the current preview and reveals the
 * selected entry in it.
 *
 * @author Sebastian Thomschke
 */
final class PreviewOutlinePage extends ContentOutlinePage {

   private static final String NO_OUTLINE = "No outline available";

   // Labels can repeat, and comparing or hashing an OutlineEntry record would also traverse its entire subtree.
   private static final IElementComparer BY_TARGET = new IElementComparer() {
      @Override
      public boolean equals(final @NonNullByDefault({}) Object left, final @NonNullByDefault({}) Object right) {
         return left == right || left instanceof final OutlineEntry first && right instanceof final OutlineEntry second && first.targetId()
            .equals(second.targetId());
      }

      @Override
      public int hashCode(final @NonNullByDefault({}) Object element) {
         return element instanceof final OutlineEntry entry ? entry.targetId().hashCode() : System.identityHashCode(element);
      }
   };

   private static final class ContentProvider implements ITreeContentProvider {
      @Override
      @SuppressWarnings("null")
      public Object[] getElements(final @Nullable Object input) {
         if (input instanceof final List<?> list)
            return list.toArray();
         return input == null ? new Object[0] : new Object[] {input};
      }

      @Override
      @SuppressWarnings("null")
      public Object[] getChildren(final @NonNullByDefault({}) Object parent) {
         return parent instanceof final OutlineEntry entry ? entry.children().toArray() : new Object[0];
      }

      @Override
      public @Nullable Object getParent(final @NonNullByDefault({}) Object element) {
         return null;
      }

      @Override
      public boolean hasChildren(final @NonNullByDefault({}) Object element) {
         return element instanceof final OutlineEntry entry && !entry.children().isEmpty();
      }

      @Override
      public void inputChanged(final @NonNullByDefault({}) Viewer viewer, final @NonNullByDefault({}) Object oldInput,
            final @NonNullByDefault({}) Object newInput) {
         // nothing to do
      }
   }

   private static final class Labels extends LabelProvider {
      @Override
      public String getText(final @NonNullByDefault({}) Object element) {
         return element instanceof final OutlineEntry entry ? entry.label() : String.valueOf(element);
      }
   }

   private final Consumer<String> revealer;
   private final Consumer<PreviewOutlinePage> onDispose;
   private @Nullable List<OutlineEntry> outline;
   private boolean updating;

   /**
    * @param revealer receives the {@link OutlineEntry#targetId()} of the entry the user selected
    * @param onDispose called when the page is disposed
    */
   PreviewOutlinePage(final @Nullable List<OutlineEntry> outline, final Consumer<String> revealer,
         final Consumer<PreviewOutlinePage> onDispose) {
      this.outline = outline;
      this.revealer = revealer;
      this.onDispose = onDispose;
   }

   @Override
   public void createControl(final @NonNullByDefault({}) Composite parent) {
      super.createControl(parent);
      final var viewer = getTreeViewer();
      viewer.setComparer(BY_TARGET);
      viewer.setUseHashlookup(true);
      viewer.setContentProvider(new ContentProvider());
      viewer.setLabelProvider(new Labels());
      applyOutline(null, outline);
   }

   @Override
   public void dispose() {
      try {
         onDispose.accept(this);
      } finally {
         super.dispose();
      }
   }

   @Override
   public void selectionChanged(final @NonNullByDefault({}) SelectionChangedEvent event) {
      super.selectionChanged(event);
      if (!updating && event.getStructuredSelection().getFirstElement() instanceof final OutlineEntry entry) {
         revealer.accept(entry.targetId());
      }
   }

   /**
    * Must be called on the UI thread.
    */
   void setOutline(final @Nullable List<OutlineEntry> newOutline) {
      final var old = outline;
      // Body-only edits should leave SWT items and the user's scroll position untouched.
      if (Objects.equals(old, newOutline))
         return;
      outline = newOutline;
      applyOutline(old, newOutline);
   }

   private void applyOutline(final @Nullable List<OutlineEntry> old, final @Nullable List<OutlineEntry> newOutline) {
      final var control = getControl();
      if (control == null || control.isDisposed())
         return;

      final var viewer = getTreeViewer();
      updating = true;
      try {
         if (newOutline == null || newOutline.isEmpty()) {
            viewer.setInput(List.of(NO_OUTLINE));
         } else if (old == null || old.isEmpty()) {
            viewer.setInput(newOutline);
            viewer.expandAll();
         } else {
            // JFace scans siblings for each missing path, even with hash lookup. Remap once to discard deleted targets
            // and supply the full path to descendants whose collapsed parents have no child widgets yet.
            final var paths = new HashMap<String, TreePath>();
            indexPaths(newOutline, TreePath.EMPTY, paths);
            final var expanded = remap(viewer.getExpandedTreePaths(), paths);
            final var selected = remap(viewer.getStructuredSelection().getPaths(), paths);
            // Otherwise setInput() also tries to restore the old selection, including deleted targets.
            viewer.setSelection(TreeSelection.EMPTY, false);
            viewer.setInput(newOutline);
            viewer.setExpandedTreePaths(expanded);
            viewer.setSelection(new TreeSelection(selected, BY_TARGET), false);
         }
      } finally {
         updating = false;
      }
   }

   private static void indexPaths(final List<OutlineEntry> entries, final TreePath parent, final Map<String, TreePath> paths) {
      for (final var entry : entries) {
         final var path = parent.createChildPath(entry);
         paths.put(entry.targetId(), path);
         indexPaths(entry.children(), path, paths);
      }
   }

   private static TreePath[] remap(final @NonNullByDefault({}) TreePath[] previous, final Map<String, TreePath> paths) {
      final var restored = new ArrayList<TreePath>(previous.length);
      for (final var path : previous) {
         if (path.getLastSegment() instanceof final OutlineEntry entry) {
            final var current = paths.get(entry.targetId());
            if (current != null) {
               restored.add(current);
            }
         }
      }
      return restored.toArray(TreePath[]::new);
   }
}
