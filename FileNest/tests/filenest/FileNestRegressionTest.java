package filenest;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/**
 * Dependency-free regression checks for FileNest's in-memory DSA model.
 * Run with: java -ea -cp out filenest.FileNestRegressionTest
 */
public final class FileNestRegressionTest {
    private static int checks;

    private FileNestRegressionTest() { }

    public static void main(String[] args) throws Exception {
        testRenameMoveAndUndo();
        testRecursiveDeleteAndIndexRestoration();
        testDuplicateIndexAndPrefixSearch();
        testSaveLoadRoundTrip();
        testCorruptLoadPreservesSession();
        System.out.println("FileNest regression checks passed: " + checks);
    }

    private static void testRenameMoveAndUndo() {
        FileNestApp.FileSystemManager fs = new FileNestApp.FileSystemManager();
        FileNestApp.FolderNode source = fs.createFolder("root", "Source");
        FileNestApp.FolderNode destination = fs.createFolder("root", "Destination");
        FileNestApp.FileRecord file = fs.createFile(source.id, "draft.txt", 12, "draft");

        fs.renameNode(file.id, "final.txt");
        check("final.txt".equals(file.name), "rename updates the record name");
        check(fs.searchPrefix("final").stream().anyMatch(r -> r.id.equals(file.id)),
                "rename updates the Trie index");
        fs.undo();
        check("draft.txt".equals(file.name), "undo restores the old name");
        check(fs.searchPrefix("draft").stream().anyMatch(r -> r.id.equals(file.id)),
                "undo restores the old Trie entry");

        fs.moveNode(file.id, destination.id);
        check(destination.id.equals(file.folderId), "move updates the file's folder ID");
        fs.undo();
        check(source.id.equals(file.folderId), "undo restores the original parent");

        FileNestApp.FolderNode nested = fs.createFolder(source.id, "Nested");
        expectIllegalArgument(() -> fs.moveNode(source.id, nested.id),
                "moving a folder into its descendant is rejected");
    }

    private static void testRecursiveDeleteAndIndexRestoration() {
        FileNestApp.FileSystemManager fs = new FileNestApp.FileSystemManager();
        FileNestApp.FolderNode parent = fs.createFolder("root", "Parent");
        FileNestApp.FolderNode child = fs.createFolder(parent.id, "Child");
        FileNestApp.FileRecord first = fs.createFile(parent.id, "one.txt", 3, "one");
        FileNestApp.FileRecord second = fs.createFile(child.id, "two.txt", 3, "two");

        fs.deleteNode(parent.id);
        check(!fs.folders.containsKey(parent.id) && !fs.folders.containsKey(child.id),
                "recursive deletion removes folder IDs");
        check(!fs.records.containsKey(first.id) && !fs.records.containsKey(second.id),
                "recursive deletion removes descendant file records");
        fs.undo();
        check(fs.folders.containsKey(parent.id) && fs.folders.containsKey(child.id),
                "undo restores the complete folder subtree");
        check(fs.records.containsKey(first.id) && fs.records.containsKey(second.id),
                "undo restores descendant file records");
        check(fs.searchPrefix("one").stream().anyMatch(r -> r.id.equals(first.id)),
                "undo restores the Trie index");
    }

    private static void testDuplicateIndexAndPrefixSearch() {
        FileNestApp.FileSystemManager fs = new FileNestApp.FileSystemManager();
        FileNestApp.FolderNode folder = fs.createFolder("root", "Data");
        FileNestApp.FileRecord first = fs.createFile(folder.id, "alpha.txt", 5, "same bytes");
        FileNestApp.FileRecord second = fs.createFile(folder.id, "beta.txt", 5, "same bytes");
        check(fs.findDuplicates().size() == 2, "identical content is grouped as duplicates");
        fs.deleteFile(second.id);
        check(fs.findDuplicates().isEmpty(), "deletion removes the duplicate-index membership");
        fs.undo();
        List<FileNestApp.FileRecord> duplicates = fs.findDuplicates();
        check(duplicates.size() == 2, "undo restores duplicate-index membership");
        check(fs.searchPrefix("ALP").stream().anyMatch(r -> r.id.equals(first.id)),
                "prefix search is case-insensitive");
    }

    private static void testSaveLoadRoundTrip() throws Exception {
        FileNestApp.FileSystemManager original = new FileNestApp.FileSystemManager();
        FileNestApp.FolderNode folder = original.createFolder("root", "Saved");
        original.createFile(folder.id, "snapshot.txt", 9, "persist me");
        File snapshot = Files.createTempFile("filenest-regression-", ".fns").toFile();
        try {
            original.save(snapshot);
            FileNestApp.FileSystemManager restored = new FileNestApp.FileSystemManager();
            restored.load(snapshot);
            check(restored.countFiles(restored.root) == 1, "load restores file count");
            check(restored.countFolders(restored.root) == 1, "load restores folder count");
            check(restored.searchPrefix("snap").size() == 1, "load rebuilds the Trie index");
            check(restored.records.values().iterator().next().content.equals("persist me"),
                    "load restores simulated content");
            check(!restored.canUndo(), "load starts with an empty undo history");
        } finally {
            Files.deleteIfExists(snapshot.toPath());
        }
    }


    private static void testCorruptLoadPreservesSession() throws Exception {
        FileNestApp.FileSystemManager fs = new FileNestApp.FileSystemManager();
        FileNestApp.FolderNode live = fs.createFolder("root", "KeepMe");
        fs.createFile(live.id, "live.txt", 4, "safe");
        File snapshot = Files.createTempFile("filenest-corrupt-", ".fns").toFile();
        try {
            fs.save(snapshot);
            Files.write(snapshot.toPath(), new byte[] { 0x55, 0x66 }, java.nio.file.StandardOpenOption.APPEND);
            try {
                fs.load(snapshot);
                throw new AssertionError("load must reject trailing bytes");
            } catch (java.io.IOException expected) {
                check(fs.folders.containsKey(live.id), "failed load preserves the existing folder tree");
                check(fs.records.values().stream().anyMatch(r -> r.name.equals("live.txt")),
                        "failed load preserves existing file records");
            }
        } finally {
            Files.deleteIfExists(snapshot.toPath());
        }
    }

    private static void expectIllegalArgument(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message + " (expected IllegalArgumentException)");
        } catch (IllegalArgumentException expected) {
            check(true, message);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
