/*
 * SPDX-FileCopyrightText: © Sebastian Thomschke and contributors.
 * SPDX-FileContributor: Sebastian Thomschke
 * SPDX-License-Identifier: EPL-2.0
 * SPDX-ArtifactOfProjectHomePage: https://github.com/sebthom/previewer-eclipse-plugin
 */
package de.sebthom.eclipse.previewer.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jface.viewers.ITreeContentProvider;
import org.eclipse.jface.viewers.ITreeSelection;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.viewers.SelectionChangedEvent;
import org.eclipse.jface.viewers.StructuredSelection;
import org.eclipse.jface.viewers.TreePath;
import org.eclipse.jface.viewers.TreeViewer;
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

   private static final class ContentProvider implements ITreeContentProvider {
      @Override
      public Object[] getElements(final @NonNullByDefault({}) Object input) {
         if (input instanceof final List<?> list)
            return list.toArray();
         return input == null ? new Object[0] : new Object[] {input};
      }

      @Override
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
      outline = newOutline;
      applyOutline(old, newOutline);
   }

   private void applyOutline(final @Nullable List<OutlineEntry> old, final @Nullable List<OutlineEntry> newOutline) {
      final var control = getControl();
      if (control == null || control.isDisposed())
         return;

      final var viewer = getTreeViewer();
      final Set<List<String>> expandedPaths = new HashSet<>();
      List<String> selectedPath = List.of();
      final boolean firstLoad = old == null || old.isEmpty();
      if (!firstLoad) {
         for (final TreePath path : viewer.getExpandedTreePaths()) {
            expandedPaths.add(toLabelPath(path));
         }
         final ITreeSelection sel = viewer.getStructuredSelection();
         if (sel.getFirstElement() instanceof OutlineEntry && sel.getPaths().length > 0) {
            selectedPath = toLabelPath(sel.getPaths()[0]);
         }
      }

      updating = true;
      try {
         final boolean hasOutline = newOutline != null && !newOutline.isEmpty();
         viewer.setInput(hasOutline ? newOutline : List.of(NO_OUTLINE));
         if (newOutline != null && hasOutline) {
            if (firstLoad) {
               viewer.expandAll();
            } else {
               restoreState(viewer, newOutline, List.of(), expandedPaths, selectedPath);
            }
         }
      } finally {
         updating = false;
      }
   }

   private void restoreState(final TreeViewer viewer, final List<OutlineEntry> entries, final List<String> parentPath,
         final Set<List<String>> expandedPaths, final List<String> selectedPath) {
      for (final OutlineEntry entry : entries) {
         final var path = new ArrayList<>(parentPath);
         path.add(entry.label());
         if (expandedPaths.contains(path)) {
            viewer.setExpandedState(entry, true);
         }
         if (path.equals(selectedPath)) {
            viewer.setSelection(new StructuredSelection(entry));
         }
         restoreState(viewer, entry.children(), path, expandedPaths, selectedPath);
      }
   }

   private static List<String> toLabelPath(final TreePath path) {
      final var labels = new ArrayList<String>(path.getSegmentCount());
      for (int i = 0; i < path.getSegmentCount(); i++) {
         if (path.getSegment(i) instanceof final OutlineEntry entry) {
            labels.add(entry.label());
         }
      }
      return labels;
   }
}
