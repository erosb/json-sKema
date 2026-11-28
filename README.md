# json-sKema

## Usage

[See the documentation](https://erosb.github.io/json-sKema/)

## Contribution guideline

Local environment setup:

_Prerequisite: JDK and Maven installed_

```
git clone https://github.com/erosb/json-sKema.git
cd json-sKema
git submodule init
git submodule update
```

### Building the project:

`mvn clean package`

### Building the project and running the official test suite:

Test annotated with `@Tag("acceptance")` require the test suite to be pulled using:

`git submodule update --init --recursive`

Then run the tests:

`mvn clean verify`

### Building the project without running the official test suite:
`mvn clean package -Dgroups='!acceptance'`
