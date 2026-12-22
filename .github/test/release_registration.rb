# frozen_string_literal: true

require 'yaml'
require 'open3'

def workflow(name)
  YAML.safe_load(File.read(".github/workflows/#{name}.yml"), aliases: true)
end

release = workflow('release')
job = release.fetch('jobs').fetch('build')
inputs = job.fetch('with')
abort 'Expected immediate registration for a real hybrid release' unless
  inputs['flow-type'] == 'hybrid' && inputs['register-release-immediately'] == true &&
  inputs.fetch('dry-run', false) == false && job['secrets'] == 'inherit'
smoke = workflow('release-smoke').fetch('jobs').fetch('smoke')
abort 'Smoke must use the same workflow without publishing' unless
  smoke['uses'] == job['uses'] && smoke.dig('with', 'dry-run') == true

# Both workflows must route the same publications to the shared registry.
expected = %w[:cli:maven :core:maven].sort
[inputs, smoke.fetch('with')].each do |config|
  abort 'Unexpected publication routing' unless config.fetch('github-packages-publications').split(',').map(&:strip).sort == expected &&
    config['github-packages-repository'] == 'octopusden/octopus-maven-packages' && config.fetch('publish-to-nexus', true) == true
end

# Read the exact version selected by release.yml as data. Never run a release.
path = '.github/workflows/common-java-gradle-release.yml'
ref = job.fetch('uses').match(/\Aoctopusden\/octopus-base\/#{Regexp.escape(path)}@(v\d+\.\d+\.\d+)\z/)
abort 'Expected a versioned Gradle release' unless ref
source, status = Open3.capture2('gh', 'api', "repos/octopusden/octopus-base/contents/#{path}?ref=#{ref[1]}",
                               '-H', 'Accept: application/vnd.github.raw+json')
abort 'Cannot read the shared release workflow' unless status.success?
jobs = YAML.safe_load(source, aliases: true).fetch('jobs')
build = 'prepare-build-publish-release'
tag = jobs.fetch('tag-and-release')
registration_workflow = './.github/workflows/common-register-release.yml'
registration_jobs = jobs.select { |_, config| config['uses'] == registration_workflow }
abort "Expected only register-release-in-log to call #{registration_workflow}, got #{registration_jobs.keys.inspect}" unless
  registration_jobs.keys == ['register-release-in-log']
register = registration_jobs.fetch('register-release-in-log')
abort 'Tagging must follow successful publication' unless jobs.key?(build) &&
  Array(tag['needs']) == [build] && tag['if'] == '${{ !inputs.dry-run }}'
abort 'Registration must wait for successful publication and tagging and exclude dry runs' unless
  register.fetch('needs').sort == [build, 'tag-and-release'] &&
  register['if'] == 'inputs.register-release-immediately && !inputs.dry-run' &&
  register.dig('with', 'release-version') == '${{ needs.prepare-build-publish-release.outputs.build-version }}'

abort "Unexpected second registration path" if File.exist?(".github/workflows/check-and-register.yml")
puts "Release registration checks passed for #{ref[1]}"
