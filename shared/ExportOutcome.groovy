
/* Rendered storage format plus what happened to the carried-over decisions. */
class ExportOutcome {
    String storage
    int decisionsRead
    int decisionsCarried
    List<String> orphanKeys = new ArrayList<String>()
    List<String> warnings = new ArrayList<String>()
}
