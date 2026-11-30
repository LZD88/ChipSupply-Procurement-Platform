"""Run native Maven integration tests in a disposable MySQL schema (no Docker).

Use the Agent project's Python environment, which already includes pymysql/dotenv.
Only the random schema created by this invocation is removed.
"""
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from uuid import uuid4

import pymysql
from dotenv import dotenv_values

def main():
    root = Path(__file__).resolve().parents[1]
    values = {**dotenv_values(root.parent / 'ChipChain-Procurement-Agent/.env'), **os.environ}
    schema = 'chip_reliability_test_' + uuid4().hex[:12]
    assert re.fullmatch(r'chip_reliability_test_[0-9a-f]{12}', schema)
    options = dict(host=values.get('MYSQL_HOST', 'localhost'), port=int(values.get('MYSQL_PORT', 3306)),
                   user=values.get('MYSQL_USER', 'root'), password=values.get('MYSQL_PASSWORD', ''),
                   charset='utf8mb4', autocommit=True)
    connection = pymysql.connect(**options)
    try:
        with connection.cursor() as cursor:
            cursor.execute(f'CREATE DATABASE `{schema}` CHARACTER SET utf8mb4')
            cursor.execute(f'USE `{schema}`')
            # Extract real table DDL only; do not import demonstrations or change any existing schema.
            ddl = (root / 'src/main/resources/db/schema.sql').read_text(encoding='utf-8')
            for statement in re.findall(r'CREATE TABLE IF NOT EXISTS .*?;', ddl, re.S):
                cursor.execute(statement)
        env = dict(os.environ, CHIP_TEST_DB_URL=f"jdbc:mysql://{options['host']}:{options['port']}/{schema}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
                   CHIP_TEST_DB_USER=options['user'], CHIP_TEST_DB_PASSWORD=options['password'])
        arguments = sys.argv[1:]
        if '--benchmark' in arguments:
            arguments.remove('--benchmark')
            env['CHIP_ANALYTICS_BENCHMARK']='true'
        maven = os.getenv('MAVEN_BIN') or shutil.which('mvn') or 'D:/codex/tools/apache-maven-3.9.11/bin/mvn.cmd'
        result = subprocess.run([maven, '-q', 'test', *arguments], cwd=root, env=env)
        return result.returncode
    finally:
        with connection.cursor() as cursor:
            cursor.execute(f'DROP DATABASE IF EXISTS `{schema}`')
        connection.close()

if __name__ == '__main__':
    raise SystemExit(main())
