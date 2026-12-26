// The local repository outlives the runs: an earlier install must not pass for this one.
new File(localRepositoryPath, ['com', 'acme', 'concleak'].join(File.separator)).deleteDir()
true
