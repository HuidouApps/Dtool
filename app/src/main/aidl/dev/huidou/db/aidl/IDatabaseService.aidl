package dev.huidou.db.aidl;

interface IDatabaseService {
    // 数据库操作
    List<String> getDatabases();
    boolean createDatabase(String dbName);
    boolean deleteDatabase(String dbName);
    boolean renameDatabase(String oldName, String newName);
    long getDatabasesTotalSize();

    // 表操作
    List<String> getTables(String dbName);
    boolean createTable(String dbName, String tableName, String columns);
    boolean dropTable(String dbName, String tableName);
    
    // 表结构查询
    String getTableStructure(String dbName, String tableName);
    
    // 数据操作
    String queryData(String dbName, String tableName, String columns, 
                     String selection, String selectionArgs, String orderBy);
    boolean insertData(String dbName, String tableName, String values);
    boolean updateData(String dbName, String tableName, String values, 
                       String whereClause, String whereArgs);
    boolean deleteData(String dbName, String tableName, 
                       String whereClause, String whereArgs);

    // 分页查询（大表安全读取，追加在末尾以兼容旧版服务）
    long countRows(String dbName, String tableName, String selection, String selectionArgs);
    String queryDataPaged(String dbName, String tableName, String columns,
                          String selection, String selectionArgs, String orderBy,
                          int limit, int offset);

    // 数据库文件元数据（JSON 数组：name / size / last_modified），追加在末尾以兼容旧版服务
    String getDatabasesMetadata();
}
