# 项目脚本

脚本默认使用项目升级后的 JDK 21、Maven 3.9.14、指定 Maven 配置文件和本地仓库。

构建入口会统一使用 UTF-8，并将 JDK/Maven 编译诊断切换为英文，避免 Windows 终端中中文 `javac` 提示出现乱码。

## 常用命令

```powershell
.\scripts\compile.ps1
.\scripts\clean.ps1
.\scripts\package.ps1
.\scripts\start.ps1
.\scripts\stop.ps1
```

## Maven 参数

通用 Maven 参数可以直接传递给 `build.ps1`：

```powershell
.\scripts\build.ps1 -DskipTests clean package
```

脚本也支持通过环境变量覆盖默认路径：

```powershell
$env:MAVEN_HOME = 'D:\Workspace\DevTools\utils\Maven\apache-maven-3.9.14'
$env:PROJECT_JAVA_HOME = 'D:\Study\Java\utils\jdk-21'
$env:MAVEN_SETTINGS = 'D:\Workspace\DevTools\utils\Maven\apache-maven-3.9.14\conf\settings.xml'
$env:MAVEN_REPO_LOCAL = 'D:\Workspace\DevTools\utils\Maven\apache-maven-3.9.14\mvn_repo'
```

## 启停说明

- `start.ps1` 会优先使用 `target` 中最新的可执行 JAR；不存在时自动执行打包。
- 进程 PID 保存到项目根目录的 `app.pid`。
- 应用日志写入 `logs/application.log`。
- 应用错误日志写入 `logs/application-error.log`。
- `stop.ps1` 根据 `app.pid` 停止应用并删除 PID 文件。
- 启动前需要确保 MySQL 和 Redis 已按当前环境配置启动。
