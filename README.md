# TestIT Kotlin Integrations
The repository contains new versions of adaptors for Kotlin test frameworks.

## Compatibility of Adapters and TMS

| Test IT | Kotest        |
|---------|---------------|
| 5.0     | 0.1.0         |
| 5.2     | 0.2.0         |
| 5.3     | 0.5.1-TMS-5.3 |
| 5.4     | 0.6.3-TMS-5.4 |
| 5.5     | 0.7.1-TMS-5.5 |
| 5.6     | 0.8.0-TMS-5.6 |
| 5.7     | 1.0.1-TMS-5.7 |
| 5.8     | 1.2.0-TMS-5.8 |
| Cloud   | 0.9.0 +       |

1. For current versions, see the releases tab. 
2. Starting with 5.2, we have added a TMS postscript, which means that the utility is compatible with a specific enterprise version. 
3. If you are in doubt about which version to use, check with the support staff: support@testit.software or https://help.testit.software/help

## Install (TMS 6.0+)

For **TMS 6.0+** adapter versions use [JitPack](https://jitpack.io/#testit-tms/adapters-kotlin).  
Coordinates: `com.github.testit-tms.adapters-kotlin:<module>:<tag>`  
(replace `<module>` / `<tag>`, e.g. `testit-adapter-kotest` / `2.1.3-TMS-6.0`).

### Gradle (Kotlin DSL)

```kotlin
repositories {
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
}

dependencies {
    implementation("com.github.testit-tms.adapters-kotlin:testit-adapter-kotest:2.1.3-TMS-6.0")
}
```

### Gradle (Groovy)

```groovy
repositories {
    mavenCentral()
    maven { url 'https://jitpack.io' }
}

dependencies {
    implementation 'com.github.testit-tms.adapters-kotlin:testit-adapter-kotest:2.1.3-TMS-6.0'
}
```

### Maven

```xml
<repositories>
  <repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
  </repository>
</repositories>

<dependencies>
  <dependency>
    <groupId>com.github.testit-tms.adapters-kotlin</groupId>
    <artifactId>testit-adapter-kotest</artifactId>
    <version>2.1.3-TMS-6.0</version>
  </dependency>
</dependencies>
```

Supported test frameworks :
 1. [Kotest](https://kotest.io/docs/framework/framework.html)

## What's new in 1.0.0?

- New logic with a fix for test results loading
- Added sync-storage subprocess usage for worker synchronization on port **49152** by defailt.

## What's new in 1.1.0?

- Added `importRealtime` flag: real-time upload (default) or deferred batch upload at suite end. See [docs/import-realtime.md](docs/import-realtime.md).
- `LinkType` for links defaults to `Related` when not specified.

## What's new in 2.0.0?

- Test run tags and links: `testRunTags` / `TMS_TEST_RUN_TAGS`, `testRunLinks` / `TMS_TEST_RUN_LINKS`. Applied on create and merged early into an existing run. See [docs/test-run-tags-links.md](docs/test-run-tags-links.md).
- Autotest layer (test pyramid): `@Layer` / `TestLayers`, `TestItContext.layer`. See [docs/autotest-layer.md](docs/autotest-layer.md).
- Documented test run link types: `Related`, `BlockedBy`, `Defect`, `Issue`, `Requirement`, `Repository`.

### How to run 1.0+ locally?

You can change nothing, it's full compatible with previous versions of adapters for local run on all OS.

### How to run in an isolated environment?

The adapter tries to download the correct sync-storage version from GitHub. If that is not possible, prepare the sync-storage binary yourself:

1. Find the sync-storage version for your adapter release: check out the release tag and look for the `SYNC_STORAGE_VERSION` value in SyncStorageRunner.kt. 

2. Download the correct binary for your OS and version from our [release page](https://github.com/testit-tms/sync-storage-public/releases).

3. Place the downloaded binary at `./build/.caches/syncstorage-v0.3.3-windows_amd64.exe` in your test project (the version in the filename is an example).

4. Run your tests as usual; the adapter will pick up and run the version specified in `SYNC_STORAGE_VERSION`.

### How to run 1.0+ with CI/CD?

For CI/CD pipelines, we recommend starting the sync-storage instance before the adapter and waiting for its completion within the same job.

It can be OK for `adapterMode=2` and automatic creation of new test-run + call for `curl -v http://127.0.0.1:49152/wait-completion || true` in the end.  

There is a guide how to do everything with `adapterMode` `1` or `0`:

You can see how we implement this [here.](https://github.com/testit-tms/adapters-js/tree/main/.github/workflows/test.yml#143) 

- to get the latest version of sync-storage, please use our [script](https://github.com/testit-tms/adapters-js/tree/main/scripts/curl_last_version.sh)

- To download a specific version of sync-storage, use our [script](https://github.com/testit-tms/adapters-js/tree/main/scripts/get_sync_storage.sh) and pass the desired version number as the first parameter. Sync-storage will be downloaded as `.caches/syncstorage-linux-amd64`

1. Create an empty test run using `testit-cli` or use an existing one, and save the `testRunId`.
1.1 (alternative) You can use `curl + jq` to create empty test run, there is an example for github actions:

```bash
mkdir -p "$(dirname "${{ env.TEMP_FILE }}")"
BASE_URL="${{ env.TMS_URL }}"
BASE_URL="${BASE_URL%/}"
BODY=$(jq -nc \
    --arg projectId "${{ env.TMS_PROJECT_ID }}" \
    --arg name "${{ env.TMS_TEST_RUN_NAME }}" \
    '{projectId: $projectId, name: $name}')

curl -sS -f -X POST "${BASE_URL}/api/v2/testRuns" \
    -H "accept: application/json" \
    -H "Content-Type: application/json" \
    -H "Authorization: PrivateToken ${{ env.TMS_PRIVATE_TOKEN }}" \
    -d "$BODY" \
    | jq -er '.id' > "${{ env.TEMP_FILE }}"

echo "TMS_TEST_RUN_ID=$(<${{ env.TEMP_FILE }})" >> $GITHUB_ENV
echo "TMS_TEST_RUN_ID=$(<${{ env.TEMP_FILE }})" >> .env
export TMS_TEST_RUN_ID=$(<${{ env.TEMP_FILE }})
```

2. Start **sync-storage** with the correct parameters as a background process (alternatives to nohup can be used). Stream the log output to the `service.log` file:
```bash
nohup .caches/syncstorage-linux-amd64 --testRunId ${{ env.TMS_TEST_RUN_ID }} --port 49152 \
    --baseURL ${{ env.TMS_URL }} --privateToken ${{ env.TMS_PRIVATE_TOKEN }}  > service.log 2>&1 & 
```
3. Start the adapter using adapterMode=1 or adapterMode=0 for the selected testRunId.
4. Wait for sync-storage to complete background jobs by calling:
```bash
curl -v http://127.0.0.1:49152/wait-completion?testRunId=${{ env.TMS_TEST_RUN_ID }} || true
```
5. You can read the sync-storage logs from the service.log file.

#### 🚀 Warning
- If value from @WorkItemId annotation not found in TMS then test result will NOT be uploaded.


## Metadata of autotest

Use metadata to specify information about autotest.


Description of metadata:

* `externalId` - unique internal autotest ID (used in Test IT)
* `links` - links listed in the autotest card
* `workItemId` - a value that links an autotest with a manual test. Receives a single globalId
* `workItemIds` - links an autotest with manual tests. Receives an array of manual tests' IDs
* `attachments` - autotests attachments list
* `name` - internal autotest name (used in Test IT)
* `title` - autotest name specified in the autotest card. If not specified, the name from the displayName method is used
* `message` - autotest message
* `itemStatus` - autotest itemStatus 
* `description` - autotest description specified in the autotest card
* `labels` - labels listed in the autotest card
* `tags` - tags listed in the autotest card


All autotest metadata described with `TestItContext` class using `testCase.setContext()`: 

```kotlin
data class TestItContext (
    var uuid: String? = null,
    var externalId: String? = null,
    var links: MutableList<LinkItem>? = null,
    var workItemId: String? = null,
    var workItemIds: MutableList<String>? = null,
    var attachments: MutableList<String>? = null,
    var name: String? = null,
    var title: String? = null,
    var message: String? = null,
    var itemStatus: ItemStatus? = null,
    var description: String? = null,
    var parameters: MutableMap<String, String>? = null,
    var labels: MutableList<Label>? = null,
    var tags: MutableList<String>? = null,
)
```

Example: 

```kotlin
 testCase.setContext(TestItContext(
    name = "isPythagTriple($a, $b, $c)",
    labels = mutableListOf(Label("123"))
))
```



## Examples

### Default example:

```kotlin
package org.example.tests

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import ru.testit.listener.TestItReporter
import ru.testit.models.LinkItem
import ru.testit.models.LinkType
import ru.testit.models.TestItContext
import ru.testit.utils.*

// isStepContainer true, 2 tests, before + after(failed): failed
class BeforePassedAfterPassed : DescribeSpec({
    // enable steps by true parameter
    extensions(TestItReporter(true))
    beforeTest {
    }
    // executes even if beforeTest is failed
    afterTest {
        it.testItAfterTest {
            "afterTest" shouldBe "failed"
        }
    }
    it("test1 passed, afterTest failed -> failed") {
        3 + 4 shouldBe 7
    }
    it("test2 failed, afterTest failed -> failed") {
        "TestBody" shouldBe "Failed"
    }
})

```


### Steps container example

```kotlin
package org.example.tests

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import ru.testit.listener.TestItReporter
import ru.testit.models.LinkItem
import ru.testit.models.LinkType
import ru.testit.models.TestItContext
import ru.testit.utils.*

// isStepContainer true, 1 test, 2 steps before + after(failed): ok + failed
class BeforeAfterSteps : DescribeSpec({
    extensions(TestItReporter(true))

    beforeTest {
        it.setSetupName("beforeTest")
    }

    // executes even if beforeTest is failed
    afterTest {
        it.a.setTeardownName("afterTest")
        it.testItAfterTest {
        }
    }

    describe("describe step container test") {
        testCase.asStepContainer()
        testCase.setContext(
            TestItContext(
                links = mutableListOf(
                    LinkItem(url = "https://google.com", title = "",
                    description = "", type = LinkType.BLOCKED_BY)
                )
            )
        )
        it("an inner step1 - failed") {
            "Step1" shouldBe "Failed"
        }
        it("an inner step2 - pass") {
            3 + 4 shouldBe 7
        }
    }
})
```

### Step container with FunSpec style

```kotlin
package org.example.tests

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import ru.testit.listener.TestItReporter
import ru.testit.models.Label
import ru.testit.models.TestItContext
import ru.testit.utils.asStepContainer
import ru.testit.utils.setContext

class StepContextTest : FunSpec({
   extensions(TestItReporter(true, ))


   context("fun step spec test") {
       testCase.asStepContainer()
       testCase.setContext(TestItContext(
           labels = mutableListOf(Label("some label1"))
       ))

       test("shouldFail_") {
           true shouldBe false
       }

       test("shouldPass") {
           true shouldBe true
       }
   }

})

```

### Parametrized test example

```kotlin
package org.example.tests

import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe
import ru.testit.listener.TestItReporter
import ru.testit.models.Label
import ru.testit.models.TestItContext
import ru.testit.utils.setContext
import ru.testit.utils.testItAfterTest


data class PythagTriple(val a: Int, val b: Int, val c: Int)
fun isPythagTriple(a: Int, b: Int, c: Int): Boolean = a * a + b * b == c * c


class NestingTest : FunSpec({
   val testit = TestItReporter(true)
   extensions(testit)

   context("Pythag triples tests") {
       withData(
           PythagTriple(3, 4, 5),
           PythagTriple(6, 8, 10),
           PythagTriple(8, 15, 17),
           PythagTriple(7, 24, 25),
           PythagTriple(7, 7, 7),

           ) { (a, b, c) ->
           testCase.setContext(TestItContext(
               name = "isPythagTriple($a, $b, $c)",
               labels = mutableListOf(Label("123"))
           ))
           isPythagTriple(a, b, c) shouldBe true
       }
   }

})
```
