/**
 * Web Worker for AndroidX WebWorkerSQLiteDriver using @sqlite.org/sqlite-wasm.
 *
 * Implements the WebWorkerSQLiteDriver JSON message protocol:
 * - 'open': Opens a database connection (supports ':memory:' and 'opfs-sahpool' persistent storage).
 * - 'prepare': Prepares an SQL statement and returns statement metadata (column names, parameter count).
 * - 'step': Binds parameters, steps through all rows, and returns rows and column types.
 * - 'close': Closes a statement or database connection.
 * - 'unlink': Unlinks/deletes a persistent database file from the OPFS SAH pool (for test cleanup).
 *
 * NOTE on Single-Tab OPFS Assumption:
 * The 'opfs-sahpool' VFS obtains an exclusive lock on the Origin Private File System pool for the
 * origin. Multi-tab coordination (via BroadcastChannel leader election or proxying) is deferred
 * per ADR-0027 and can be added transparently within this worker script.
 */

import sqlite3InitModule from './sqlite3.mjs';

let sqlite3Promise = null;
let poolUtilPromise = null;

function getSqlite3() {
    if (!sqlite3Promise) {
        sqlite3Promise = sqlite3InitModule();
    }
    return sqlite3Promise;
}

async function getPoolUtil(sqlite3) {
    if (!poolUtilPromise) {
        poolUtilPromise = sqlite3.installOpfsSAHPoolVfs({
            name: 'opfs-sahpool',
            clearOnInit: false,
        });
    }
    return poolUtilPromise;
}

// Maps to track active database connections and prepared statements by ID
const databases = new Map();
const statements = new Map();

let nextDatabaseId = 1;
let nextStatementId = 1;

async function handleOpen(requestData) {
    const sqlite3 = await getSqlite3();
    const fileName = requestData.fileName;
    let db;
    if (fileName === ':memory:' || fileName === '') {
        db = new sqlite3.oo1.DB(':memory:', 'c');
    } else {
        const poolUtil = await getPoolUtil(sqlite3);
        const normalizedName = fileName.startsWith('/') ? fileName : '/' + fileName;
        db = new poolUtil.OpfsSAHPoolDb(normalizedName);
    }
    const dbId = nextDatabaseId++;
    databases.set(dbId, db);
    return { databaseId: dbId };
}

function handlePrepare(requestData) {
    const database = databases.get(requestData.databaseId);
    if (!database) {
        throw new Error('Invalid database ID: ' + requestData.databaseId);
    }
    const stmt = database.prepare(requestData.sql);
    const stmtId = nextStatementId++;
    statements.set(stmtId, stmt);

    const columnNames = [];
    for (let i = 0; i < stmt.columnCount; i++) {
        columnNames.push(stmt.getColumnName(i));
    }
    const parameterCount = stmt.parameterCount;

    return {
        statementId: stmtId,
        parameterCount: parameterCount,
        columnNames: columnNames,
    };
}

async function handleStep(requestData) {
    const sqlite3 = await getSqlite3();
    const stmt = statements.get(requestData.statementId);
    if (!stmt) {
        throw new Error('Invalid statement ID: ' + requestData.statementId);
    }

    stmt.reset(true);

    if (requestData.bindings && requestData.bindings.length > 0) {
        for (let i = 0; i < requestData.bindings.length; i++) {
            let binding = requestData.bindings[i];
            stmt.bind(i + 1, binding);
        }
    }

    const rows = [];
    const columnTypes = [];

    let firstRow = true;
    while (stmt.step()) {
        if (firstRow) {
            for (let i = 0; i < stmt.columnCount; i++) {
                columnTypes.push(sqlite3.capi.sqlite3_column_type(stmt.pointer, i));
            }
            firstRow = false;
        }
        rows.push(stmt.get([]));
    }

    if (firstRow) {
        for (let i = 0; i < stmt.columnCount; i++) {
            columnTypes.push(5); // SQLITE_NULL default for empty result sets
        }
    }

    return {
        rows: rows,
        columnTypes: columnTypes,
    };
}

function handleClose(requestData) {
    if (requestData.statementId !== undefined && requestData.statementId !== null) {
        const stmt = statements.get(requestData.statementId);
        if (stmt) {
            try {
                stmt.finalize();
            } finally {
                statements.delete(requestData.statementId);
            }
        }
    }
    if (requestData.databaseId !== undefined && requestData.databaseId !== null) {
        const db = databases.get(requestData.databaseId);
        if (db) {
            try {
                db.close();
            } finally {
                databases.delete(requestData.databaseId);
            }
        }
    }
}

async function handleExists(requestData) {
    const sqlite3 = await getSqlite3();
    const poolUtil = await getPoolUtil(sqlite3);
    const fileName = requestData.fileName;
    const normalizedName = fileName.startsWith('/') ? fileName : '/' + fileName;
    const files = poolUtil.getFileNames();
    return { exists: files.includes(normalizedName) };
}

async function handleUnlink(requestData) {
    const sqlite3 = await getSqlite3();
    const poolUtil = await getPoolUtil(sqlite3);
    const fileName = requestData.fileName;
    const normalizedName = fileName.startsWith('/') ? fileName : '/' + fileName;
    try {
        poolUtil.unlink(normalizedName);
    } catch (e) {
        // Best effort file unlink
    }
    return { success: true };
}

self.onmessage = async (event) => {
    const msg = event.data;
    if (!msg || typeof msg !== 'object') return;

    const id = msg.id;
    const data = msg.data;

    if (!data || !data.cmd) {
        if (id !== undefined) {
            self.postMessage({ id: id, error: "Missing 'cmd' in request" });
        }
        return;
    }

    try {
        let result = null;
        switch (data.cmd) {
            case 'open':
                result = await handleOpen(data);
                break;
            case 'prepare':
                result = handlePrepare(data);
                break;
            case 'step':
                result = await handleStep(data);
                break;
            case 'close':
                handleClose(data);
                return; // Close is a one-way command in WebWorkerSQLiteDriver protocol
            case 'exists':
                result = await handleExists(data);
                break;
            case 'unlink':
                result = await handleUnlink(data);
                break;
            default:
                throw new Error("Unknown command: '" + data.cmd + "'");
        }
        if (id !== undefined) {
            self.postMessage({ id: id, data: result });
        }
    } catch (err) {
        if (id !== undefined) {
            self.postMessage({ id: id, error: err.message || String(err) });
        }
    }
};
